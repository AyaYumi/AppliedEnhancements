package com.appliedenhancements.runtime;

import appeng.api.config.Actionable;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.CraftingLink;
import appeng.crafting.CraftingPlan;
import appeng.me.service.CraftingService;
import com.google.common.collect.ImmutableSet;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import org.jetbrains.annotations.Nullable;

/** The physical CPU owns only this emit-only reservation, never the managed worker's recipe or inputs. */
public final class AelisCpuLease implements ICraftingRequester {
    private static final String TICKET_KEY = "appliedenhancements:cpu_lease";

    public final UUID ticket;
    private final IGrid grid;
    private @Nullable ICraftingLink link;
    private boolean terminal;

    public AelisCpuLease(UUID ticket, IGrid grid) {
        this.ticket = Objects.requireNonNull(ticket);
        this.grid = Objects.requireNonNull(grid);
    }

    public ICraftingPlan plan(long bytes) {
        var paper = new ItemStack(Items.PAPER);
        CustomData.update(DataComponents.CUSTOM_DATA, paper, tag -> tag.putUUID(TICKET_KEY, ticket));
        var key = AEItemKey.of(paper);
        var emitted = new KeyCounter();
        emitted.add(key, 1);
        return new CraftingPlan(new GenericStack(key, 1), bytes, false, false, new KeyCounter(), emitted,
                new KeyCounter(), Map.of());
    }

    @SuppressWarnings("deprecation") // getUnsafe is read-only here; do not copy arbitrary CPU output NBT on each poll.
    public static @Nullable UUID ticketOf(ICraftingCPU cpu) {
        if (!cpu.isBusy()) {
            return null;
        }
        var status = cpu.getJobStatus();
        if (status == null || !(status.crafting().what() instanceof AEItemKey item) || !item.is(Items.PAPER)) {
            return null;
        }
        var data = item.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return null;
        }
        var tag = data.getUnsafe();
        return tag.hasUUID(TICKET_KEY) ? tag.getUUID(TICKET_KEY) : null;
    }

    public void attach(ICraftingLink requesterLink) {
        if (link != null && link != requesterLink) {
            throw new IllegalStateException("AELIS lease already has a requester link: " + ticket);
        }
        link = Objects.requireNonNull(requesterLink);
    }

    public void restore(CompoundTag saved, CraftingService service) {
        if (saved.get("link") instanceof CompoundTag linkTag) {
            var restored = new CraftingLink(linkTag, this);
            attach(restored);
            service.addLink(restored);
        }
        terminal |= saved.getBoolean("ended");
    }

    public CompoundTag save() {
        var saved = new CompoundTag();
        if (link != null) {
            var linkTag = new CompoundTag();
            link.writeToNBT(linkTag);
            saved.put("link", linkTag);
        }
        saved.putBoolean("ended", ended());
        return saved;
    }

    public boolean ended() {
        return terminal || link != null && (link.isCanceled() || link.isDone());
    }

    public void release() {
        if (link != null && !ended()) {
            link.cancel();
        }
        terminal = true;
    }

    @Override
    public @Nullable IGridNode getActionableNode() {
        return grid.getPivot();
    }

    @Override
    public ImmutableSet<ICraftingLink> getRequestedJobs() {
        return link != null && !ended() ? ImmutableSet.of(link) : ImmutableSet.of();
    }

    @Override
    public long insertCraftedItems(ICraftingLink link, AEKey what, long amount, Actionable mode) {
        // The lease is released via its link. No actual item (including ticket paper) is ever owed here.
        return 0;
    }

    @Override
    public void jobStateChange(ICraftingLink changed) {
        if (link == changed) {
            terminal = true;
        }
    }
}
