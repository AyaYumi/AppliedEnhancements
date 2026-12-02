package com.appliedenhancements.runtime;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.security.IActionHost;

class AelisManagedCpuTest {
    @Test
    void machineIdentityFollowsTheLivePivotAndNeverBorrowsAPlayer() {
        var pivot = new AtomicReference<IGridNode>();
        var grid = proxy(IGrid.class, method -> switch (method) {
            case "getPivot" -> pivot.get();
            default -> throw new AssertionError(method);
        });
        IActionHost machine = pivot::get;
        pivot.set(node(machine));
        var host = proxy(ICraftingCPU.class, method -> { throw new AssertionError(method); });
        var writes = new AtomicInteger();
        var binding = new AelisManagedCpu(grid, host, writes::incrementAndGet);

        assertSame(host, binding.host());
        assertSame(pivot.get(), binding.node());
        assertSame(machine, binding.source().machine().orElseThrow());
        assertTrue(binding.source().player().isEmpty());
        assertSame(binding.source(), binding.source());

        pivot.set(node(new Object()));
        assertTrue(binding.source().machine().isEmpty());
        assertTrue(binding.source().player().isEmpty());
        pivot.set(node(machine));
        assertSame(machine, binding.source().machine().orElseThrow());
        pivot.set(null);
        assertNull(binding.node());
        assertTrue(binding.source().machine().isEmpty());
        binding.markDirty();
        assertEquals(1, writes.get());
    }

    private static IGridNode node(Object owner) {
        return proxy(IGridNode.class, method -> switch (method) {
            case "getLevel" -> null;
            case "getOwner" -> owner;
            default -> throw new AssertionError(method);
        });
    }

    private static <T> T proxy(Class<T> type, Function<String, Object> response) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (ignored, method, args) -> response.apply(method.getName())));
    }
}
