package com.appliedenhancements.runtime;

import static org.junit.jupiter.api.Assertions.*;

import appeng.api.config.Actionable;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.CraftingJobStatus;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.storage.IStorageService;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.crafting.CraftingLink;
import appeng.crafting.execution.CraftingCpuHelper;
import appeng.me.service.CraftingService;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class AelisCpuLeaseTest {
    private static IGrid grid;

    @BeforeAll static void bootstrap() {
        LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        grid = proxy(IGrid.class, (self, method, args) -> { throw new AssertionError(method); });
    }

    @Test void physicalOrderReservesOriginalBytesButOnlyWaitsForItsOwnToken() {
        var lease = new AelisCpuLease(UUID.randomUUID(), grid);
        var plan = lease.plan(Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, plan.bytes());
        assertFalse(plan.simulation());
        assertTrue(plan.usedItems().isEmpty());
        assertTrue(plan.missingItems().isEmpty());
        assertTrue(plan.patternTimes().isEmpty());
        assertEquals(1, plan.finalOutput().amount());
        assertEquals(1, plan.emittedItems().get(plan.finalOutput().what()));
        assertEquals(lease.ticket, AelisCpuLease.ticketOf(cpu(true, plan.finalOutput())));
        var other = new AelisCpuLease(UUID.randomUUID(), grid);
        assertNotEquals(plan.finalOutput().what(), other.plan(1).finalOutput().what());
        assertNull(AelisCpuLease.ticketOf(cpu(false, null)));
        assertNull(AelisCpuLease.ticketOf(cpu(true, null)));
        assertNull(AelisCpuLease.ticketOf(cpu(true, new GenericStack(AEItemKey.of(Items.PAPER), 1))));
        assertEquals(0, lease.insertCraftedItems(null, plan.finalOutput().what(), 1, Actionable.MODULATE));
    }

    @Test void restoreRejoinsOnlyTheOwnedLinkAndReleaseCancelsOnlyItsPairedHost() {
        var lease = new AelisCpuLease(UUID.randomUUID(), grid);
        var craftId = UUID.randomUUID(); // physical CPU's AE2 link id, not the ticket
        var originalLink = new CraftingLink(CraftingCpuHelper.generateLinkData(craftId, false, true), lease);
        lease.attach(originalLink);
        var saved = lease.save();
        var storage = proxy(IStorageService.class, (self, method, args) -> {
            if (method.getName().equals("addGlobalStorageProvider")) return null;
            throw new AssertionError(method);
        });
        var service = new CraftingService(grid, storage, null);
        var restored = new AelisCpuLease(lease.ticket, grid);
        restored.restore(saved, service);
        var restoredLink = restored.getRequestedJobs().iterator().next();
        assertNotSame(originalLink, restoredLink);
        assertEquals(craftId, restoredLink.getCraftingID());

        var physical = cpu(false, null);
        var cpuSide = new CraftingLink(CraftingCpuHelper.generateLinkData(craftId, false, false), physical);
        service.addLink(cpuSide);
        var foreign = new AelisCpuLease(UUID.randomUUID(), grid);
        var foreignLink = new CraftingLink(CraftingCpuHelper.generateLinkData(UUID.randomUUID(), false, true), foreign);
        foreign.attach(foreignLink);
        service.addLink(foreignLink);
        restored.jobStateChange(foreignLink);
        assertFalse(restored.ended());
        assertThrows(IllegalStateException.class, () -> restored.attach(foreignLink));
        restored.release();
        assertTrue(cpuSide.isCanceled());
        assertTrue(restored.ended());
        assertTrue(restored.getRequestedJobs().isEmpty());
        assertFalse(foreign.ended());
        assertFalse(originalLink.isCanceled());
        var recoveredTerminal = new AelisCpuLease(lease.ticket, grid);
        recoveredTerminal.restore(restored.save(), service);
        assertTrue(recoveredTerminal.ended());
    }

    private static ICraftingCPU cpu(boolean busy, GenericStack output) {
        return proxy(ICraftingCPU.class, (self, method, args) -> switch (method.getName()) {
            case "isBusy" -> busy;
            case "getJobStatus" -> {
                assertTrue(busy, "never poll an idle CPU for its job status");
                yield output == null ? null : new CraftingJobStatus(output, 1, 0, 0);
            }
            default -> throw new AssertionError(method);
        });
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
