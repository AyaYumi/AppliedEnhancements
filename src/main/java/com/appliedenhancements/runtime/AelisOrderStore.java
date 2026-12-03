package com.appliedenhancements.runtime;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

/** Server-thread custody of managed crafting workers, independent of the lifetime of any grid. */
public final class AelisOrderStore extends SavedData {
    private static final String NAME = "appliedenhancements_aelis_orders";
    private static final Factory<AelisOrderStore> FACTORY = new Factory<>(AelisOrderStore::new, AelisOrderStore::load);

    private record Order<T>(CompoundTag lease, GlobalPos anchor, T state) {
        <U> Order<U> withState(U state) {
            return new Order<>(lease, anchor, state);
        }
    }

    // A ticket has exactly one owner: its worker while bound, its saved bytes otherwise.
    private final Map<UUID, Order<CraftingCPUCluster>> live = new HashMap<>();
    private final Map<UUID, Order<CompoundTag>> cold = new HashMap<>();
    // Once an operator claims a cold order, it can only refund inventory, never resume recipes.
    private final Map<UUID, ListTag> refunds = new HashMap<>();
    private boolean refunding;
    private HolderLookup.Provider registries;

    private AelisOrderStore() {}

    public static AelisOrderStore get(ServerLevel level) {
        var overworld = level.getServer().overworld();
        var store = overworld.getDataStorage().computeIfAbsent(FACTORY, NAME);
        store.registries = overworld.registryAccess();
        return store;
    }

    public boolean isEmpty() {
        return live.isEmpty() && cold.isEmpty() && refunds.isEmpty();
    }

    public boolean hasColdOrders() {
        return !cold.isEmpty();
    }

    public boolean contains(UUID ticket) {
        return live.containsKey(ticket) || cold.containsKey(ticket);
    }

    public boolean bound(UUID ticket) {
        return live.containsKey(ticket);
    }

    public void track(UUID ticket, CraftingCPUCluster worker, CompoundTag lease, GlobalPos anchor) {
        Objects.requireNonNull(worker);
        var existing = live.get(ticket);
        if (existing != null) {
            if (existing.state() != worker) {
                throw new IllegalStateException("AELIS order already bound: " + ticket);
            }
            return;
        }
        var detached = cold.remove(ticket);
        live.put(ticket, detached == null
                ? new Order<>(lease.copy(), GlobalPos.of(anchor.dimension(), anchor.pos().immutable()), worker)
                : detached.withState(worker));
        setDirty();
    }

    public @Nullable CompoundTag checkpoint(UUID ticket) {
        var order = cold.get(ticket);
        return order == null ? null : order.state().copy();
    }

    public @Nullable CompoundTag lease(UUID ticket) {
        var order = find(ticket);
        return order == null ? null : order.lease().copy();
    }

    public @Nullable GlobalPos anchor(UUID ticket) {
        var order = find(ticket);
        return order == null ? null : order.anchor();
    }

    private @Nullable Order<?> find(UUID ticket) {
        var current = live.get(ticket);
        return current != null ? current : cold.get(ticket);
    }

    /** Snapshot so recovery can bind or forget tickets during iteration. */
    public List<UUID> ticketsAt(GlobalPos anchor) {
        var tickets = new ArrayList<UUID>();
        cold.forEach((ticket, order) -> {
            if (order.anchor().equals(anchor)) {
                tickets.add(ticket);
            }
        });
        return tickets;
    }

    public void detach(UUID ticket) {
        detach(ticket, null);
    }

    /** Capture the link's latest terminal flags at the same boundary as the worker inventory. */
    public void detach(UUID ticket, @Nullable CompoundTag latestLease) {
        var order = live.get(ticket);
        if (order != null) {
            // Serialize before removing the worker: never discard custody on a serialization failure.
            var checkpoint = snapshot(order.state(), registries);
            cold.put(ticket, latestLease == null ? order.withState(checkpoint)
                    : new Order<>(latestLease.copy(), order.anchor(), checkpoint));
            live.remove(ticket);
            setDirty();
        }
    }

    public void forget(UUID ticket) {
        if (live.remove(ticket) != null || cold.remove(ticket) != null) {
            setDirty();
        }
    }

    public enum RefundResult { NOT_FOUND, COMPLETE, REMAINDER }

    public List<String> recoverableTickets() {
        return Stream.concat(cold.keySet().stream(), refunds.keySet().stream())
                .map(UUID::toString).sorted().toList();
    }

    /** Claim a detached order and return only material still in its CPU inventory, not promised outputs. */
    public RefundResult refund(UUID ticket, MEStorage destination, IActionSource source) {
        if (refunding) return RefundResult.NOT_FOUND;
        var inventory = refunds.get(ticket);
        if (inventory == null) {
            var order = cold.get(ticket);
            if (order == null) return RefundResult.NOT_FOUND;
            // Take the order out of normal recovery before sending anything to another grid.
            inventory = order.state().getList("inventory", Tag.TAG_COMPOUND).copy();
            refunds.put(ticket, inventory);
            cold.remove(ticket);
            setDirty();
        }
        refunding = true;
        try {
            // Match AE2's ListCraftingInventory format. Keep undecodable keys intact for a later retry.
            for (int i = inventory.size() - 1; i >= 0; --i) {
                var stack = inventory.getCompound(i);
                long amount = stack.getLong("#");
                if (amount <= 0) {
                    inventory.remove(i);
                    setDirty();
                    continue;
                }
                var key = AEKey.fromTagGeneric(registries, stack);
                if (key == null) continue;
                long inserted = Math.min(amount, destination.insert(key, amount, Actionable.MODULATE, source));
                if (inserted <= 0) continue;
                if (inserted == amount) inventory.remove(i);
                else stack.putLong("#", amount - inserted);
                setDirty();
            }
            if (!inventory.isEmpty()) return RefundResult.REMAINDER;
            refunds.remove(ticket);
            setDirty();
            return RefundResult.COMPLETE;
        } finally {
            refunding = false;
        }
    }

    @Override
    public boolean isDirty() {
        // A worker's inventory can change after an autosave without a cluster dirty notification.
        return !live.isEmpty() || super.isDirty();
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        var orders = new ListTag();
        live.forEach((ticket, order) -> orders.add(encode(ticket, order, snapshot(order.state(), registries))));
        cold.forEach((ticket, order) -> orders.add(encode(ticket, order, order.state())));
        root.put("orders", orders);
        var pendingRefunds = new ListTag();
        refunds.forEach((ticket, inventory) -> {
            var record = new CompoundTag();
            record.putUUID("ticket", ticket);
            record.put("inventory", inventory.copy());
            pendingRefunds.add(record);
        });
        root.put("refunds", pendingRefunds);
        return root;
    }

    private static CompoundTag snapshot(CraftingCPUCluster worker, HolderLookup.Provider registries) {
        var checkpoint = new CompoundTag();
        worker.writeToNBT(checkpoint, registries);
        return checkpoint;
    }

    private static CompoundTag encode(UUID ticket, Order<?> order, CompoundTag checkpoint) {
        var record = new CompoundTag();
        record.putUUID("ticket", ticket);
        record.put("lease", order.lease());
        record.put("anchor", GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, order.anchor()).getOrThrow());
        record.put("worker", checkpoint);
        return record;
    }

    static AelisOrderStore load(CompoundTag root, HolderLookup.Provider registries) {
        var store = new AelisOrderStore();
        store.registries = registries;
        var orders = root.getList("orders", Tag.TAG_COMPOUND);
        for (int i = 0; i < orders.size(); i++) {
            var record = orders.getCompound(i);
            var anchor = GlobalPos.CODEC.parse(NbtOps.INSTANCE, record.get("anchor")).getOrThrow();
            store.cold.put(record.getUUID("ticket"), new Order<>(record.getCompound("lease"), anchor,
                    record.getCompound("worker")));
        }
        var pendingRefunds = root.getList("refunds", Tag.TAG_COMPOUND);
        for (int i = 0; i < pendingRefunds.size(); i++) {
            var record = pendingRefunds.getCompound(i);
            store.refunds.put(record.getUUID("ticket"), record.getList("inventory", Tag.TAG_COMPOUND));
        }
        return store;
    }
}
