package com.appliedenhancements.runtime;

import static org.junit.jupiter.api.Assertions.*;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.storage.IStorageService;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import appeng.me.service.CraftingService;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class AelisGridOrdersTest {
    private static RegistryAccess registries;

    @BeforeAll static void bootstrap() {
        LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    @Test void reconcileSkipsEmptyGridWithoutInitializedStore() {
        var grid = gridWithPivot(new AtomicReference<>());
        var service = craftingService(grid);
        var orders = new AelisGridOrders(grid, service);
        var clusters = new HashSet<CraftingCPUCluster>();

        assertDoesNotThrow(() -> orders.reconcile(clusters));
        assertTrue(clusters.isEmpty());
    }

    @Test void reconcileSkipsEmptyGridWithCachedStoreAndColdOrders() {
        var grid = gridWithPivot(new AtomicReference<>());
        var service = craftingService(grid);
        var store = AelisOrderStore.load(new CompoundTag(), registries);
        var ticket = UUID.randomUUID();
        var anchor = GlobalPos.of(Level.OVERWORLD, new BlockPos(1, 2, 3));
        store.track(ticket, new CraftingCPUCluster(BlockPos.ZERO, BlockPos.ZERO), new CompoundTag(), anchor);
        store.detach(ticket, new CompoundTag());
        assertTrue(store.hasColdOrders());

        var orders = new AelisGridOrders(grid, service, store);
        var clusters = new HashSet<CraftingCPUCluster>();

        assertDoesNotThrow(() -> orders.reconcile(clusters));
        assertTrue(clusters.isEmpty());
        assertTrue(store.hasColdOrders());
        assertTrue(store.contains(ticket));
        assertFalse(store.bound(ticket));
    }

    @Test void reconcileSkipsPivotWithoutLevel() {
        var pivot = new AtomicReference<>(nodeWithoutLevel());
        var grid = gridWithPivot(pivot);
        var service = craftingService(grid);
        var orders = new AelisGridOrders(grid, service);
        var clusters = new HashSet<CraftingCPUCluster>();

        assertDoesNotThrow(() -> orders.reconcile(clusters));
        assertTrue(clusters.isEmpty());
    }

    private static IGrid gridWithPivot(AtomicReference<IGridNode> pivot) {
        return proxy(IGrid.class, (self, method, args) -> switch (method.getName()) {
            case "getPivot" -> pivot.get();
            default -> throw new AssertionError(method);
        });
    }

    private static IGridNode nodeWithoutLevel() {
        return proxy(IGridNode.class, (self, method, args) -> switch (method.getName()) {
            case "getLevel" -> null;
            default -> throw new AssertionError(method);
        });
    }

    private static CraftingService craftingService(IGrid grid) {
        var storage = proxy(IStorageService.class, (self, method, args) -> {
            if (method.getName().equals("addGlobalStorageProvider")) return null;
            throw new AssertionError(method);
        });
        return new CraftingService(grid, storage, null);
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}
