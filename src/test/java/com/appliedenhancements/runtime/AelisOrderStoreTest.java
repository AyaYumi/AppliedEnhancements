package com.appliedenhancements.runtime;

import static org.junit.jupiter.api.Assertions.*;

import appeng.api.config.CpuSelectionMode;
import appeng.api.config.Settings;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import appeng.util.ConfigManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class AelisOrderStoreTest {
    private static RegistryAccess registries;
    private static GlobalPos anchor;

    @BeforeAll static void bootstrap() {
        LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        anchor = GlobalPos.of(Level.NETHER, new BlockPos(3, 4, 5));
    }

    @Test void liveSavesSampleTheWorkerAndOnlyDetachedOrdersCanBeRecovered() {
        var ticket = UUID.randomUUID();
        var lease = new CompoundTag();
        lease.putUUID("craftingID", UUID.randomUUID());
        var worker = new CraftingCPUCluster(BlockPos.ZERO, BlockPos.ZERO);
        var replacement = new CraftingCPUCluster(BlockPos.ZERO, BlockPos.ZERO);
        var store = AelisOrderStore.load(new CompoundTag(), registries);
        assertTrue(store.isEmpty());
        store.track(ticket, worker, lease, anchor);
        assertTrue(store.bound(ticket));
        assertFalse(store.isEmpty());
        assertFalse(store.hasColdOrders());
        assertNull(store.checkpoint(ticket));
        assertTrue(store.ticketsAt(anchor).isEmpty());
        assertThrows(IllegalStateException.class, () -> store.track(ticket, replacement, lease, anchor));
        var first = reload(store);
        store.setDirty(false); // SavedData clears this flag after each disk save.
        assertTrue(store.isDirty());

        // Change serialized cluster state without a dirty callback (no physical core in this fixture).
        ((ConfigManager) worker.getConfigManager()).registerSetting(Settings.CPU_SELECTION_MODE, CpuSelectionMode.MACHINE_ONLY);
        var second = reload(store);
        assertNotEquals(first.checkpoint(ticket), second.checkpoint(ticket));
        var terminalLease = lease.copy();
        terminalLease.putBoolean("ended", true);
        store.detach(ticket, terminalLease);
        assertEquals(terminalLease, reload(store).lease(ticket));
        assertEquals(second.checkpoint(ticket), store.checkpoint(ticket));
        assertEquals(List.of(ticket), store.ticketsAt(anchor));
        assertFalse(store.bound(ticket));
        assertTrue(store.hasColdOrders());
        assertFalse(store.isEmpty());
        assertEquals(lease, second.lease(ticket));
        assertEquals(anchor, second.anchor(ticket));

        var otherAnchor = GlobalPos.of(Level.OVERWORLD, anchor.pos());
        assertTrue(second.ticketsAt(otherAnchor).isEmpty());
        second.track(ticket, replacement, new CompoundTag(), otherAnchor);
        assertEquals(lease, second.lease(ticket));
        assertEquals(anchor, second.anchor(ticket));
        second.forget(ticket);
        assertTrue(second.isEmpty());
        assertFalse(second.hasColdOrders());
        assertFalse(reload(second).contains(ticket));
    }

    @Test void coldOrdersKeepOpaqueJobStateAndInventoryEvenAfterJobCompletion() {
        var store = AelisOrderStore.load(new CompoundTag(), registries);
        var ticket = UUID.randomUUID();
        var worker = new CraftingCPUCluster(BlockPos.ZERO, BlockPos.ZERO);
        store.track(ticket, worker, new CompoundTag(), anchor);
        var disk = store.save(new CompoundTag(), registries);
        var checkpoint = disk.getList("orders", Tag.TAG_COMPOUND).getCompound(0).getCompound("worker");
        var inventory = new ListTag();
        var stack = new CompoundTag();
        stack.putString("id", "minecraft:diamond");
        stack.putLong("#", 1L << 40);
        inventory.add(stack);
        checkpoint.put("inventory", inventory);
        var job = new CompoundTag();
        job.putLong("remainingAmount", 7);
        checkpoint.put("job", job);
        assertEquals(checkpoint, reload(AelisOrderStore.load(disk, registries)).checkpoint(ticket));

        checkpoint.remove("job");
        var finished = reload(AelisOrderStore.load(disk, registries));
        assertEquals(checkpoint, finished.checkpoint(ticket));
        finished.checkpoint(ticket).remove("inventory");
        assertEquals(checkpoint, finished.checkpoint(ticket));
        finished.forget(ticket);
        assertTrue(reload(finished).ticketsAt(anchor).isEmpty());
    }

    private static AelisOrderStore reload(AelisOrderStore store) {
        return AelisOrderStore.load(store.save(new CompoundTag(), registries), registries);
    }
}
