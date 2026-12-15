package com.appliedenhancements.mixin;

import static org.junit.jupiter.api.Assertions.*;

import appeng.crafting.inv.ListCraftingInventory;
import com.appliedenhancements.runtime.AelisCycleDispatchScope;
import java.lang.reflect.Method;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

class EcoExternalCpuDispatchMixinTest {
    private static final String SEVEN_ARG_EXECUTE =
            "execute(Ljava/lang/Object;Ljava/lang/Object;Lappeng/crafting/inv/ListCraftingInventory;ILappeng/me/service/CraftingService;Lappeng/api/networking/energy/IEnergyService;Lnet/minecraft/world/level/Level;)I";
    private static final String SIX_ARG_EXECUTE =
            "execute(Ljava/lang/Object;Lappeng/crafting/inv/ListCraftingInventory;ILappeng/me/service/CraftingService;Lappeng/api/networking/energy/IEnergyService;Lnet/minecraft/world/level/Level;)I";
    private static final String RETURN_IDLE_CREDIT =
            "Lcn/dancingsnow/neoecoae/grid/crafting/execution/dispatch/ECOCraftingEnergyTransaction;returnIdleCredit(Lappeng/api/networking/energy/IEnergyService;)V";

    @Test
    void supportsOptionalSixAndSevenArgSignaturesWithoutStartupFailure() throws Exception {
        var cpuJob = EcoExternalCpuDispatchMixin.class.getDeclaredMethod(
                "appliedenhancements$deferStandardCpuJob",
                Object.class, Object.class, ListCraftingInventory.class, int.class,
                appeng.me.service.CraftingService.class,
                appeng.api.networking.energy.IEnergyService.class,
                net.minecraft.world.level.Level.class,
                CallbackInfoReturnable.class);
        var jobOnly = EcoExternalCpuDispatchMixin.class.getDeclaredMethod(
                "appliedenhancements$deferStandardJob",
                Object.class, ListCraftingInventory.class, int.class,
                appeng.me.service.CraftingService.class,
                appeng.api.networking.energy.IEnergyService.class,
                net.minecraft.world.level.Level.class,
                CallbackInfoReturnable.class);

        assertOptionalInject(cpuJob, SEVEN_ARG_EXECUTE);
        assertOptionalInject(jobOnly, SIX_ARG_EXECUTE);
    }

    @Test
    void bothHandlersDeferOnlyTheScopedStandardJob() throws Exception {
        var host = new EcoExternalCpuDispatchMixin() {};
        var cpuJob = EcoExternalCpuDispatchMixin.class.getDeclaredMethod(
                "appliedenhancements$deferStandardCpuJob",
                Object.class, Object.class, ListCraftingInventory.class, int.class,
                appeng.me.service.CraftingService.class,
                appeng.api.networking.energy.IEnergyService.class,
                net.minecraft.world.level.Level.class,
                CallbackInfoReturnable.class);
        var jobOnly = EcoExternalCpuDispatchMixin.class.getDeclaredMethod(
                "appliedenhancements$deferStandardJob",
                Object.class, ListCraftingInventory.class, int.class,
                appeng.me.service.CraftingService.class,
                appeng.api.networking.energy.IEnergyService.class,
                net.minecraft.world.level.Level.class,
                CallbackInfoReturnable.class);
        cpuJob.setAccessible(true);
        jobOnly.setAccessible(true);

        var scopedJob = new Object();
        var otherJob = new Object();
        var stock = new ListCraftingInventory(key -> {});

        try (var ignored = AelisCycleDispatchScope.open(() -> null, scopedJob, stock)) {
            var matchedSeven = new CallbackInfoReturnable<Integer>("execute", true);
            cpuJob.invoke(host, new Object(), scopedJob, stock, 4, null, null, null, matchedSeven);
            assertTrue(matchedSeven.isCancelled());
            assertEquals(0, matchedSeven.getReturnValue());

            var unmatchedSeven = new CallbackInfoReturnable<Integer>("execute", true);
            cpuJob.invoke(host, new Object(), otherJob, stock, 4, null, null, null, unmatchedSeven);
            assertFalse(unmatchedSeven.isCancelled());

            var matchedSix = new CallbackInfoReturnable<Integer>("execute", true);
            jobOnly.invoke(host, scopedJob, stock, 4, null, null, null, matchedSix);
            assertTrue(matchedSix.isCancelled());
            assertEquals(0, matchedSix.getReturnValue());

            var unmatchedSix = new CallbackInfoReturnable<Integer>("execute", true);
            jobOnly.invoke(host, otherJob, stock, 4, null, null, null, unmatchedSix);
            assertFalse(unmatchedSix.isCancelled());
        }
    }

    private static void assertOptionalInject(Method method, String expectedDescriptor) {
        var inject = method.getAnnotation(Inject.class);
        assertNotNull(inject, () -> method.getName() + " must be annotated with @Inject");
        assertEquals(0, inject.require(), () -> method.getName() + " must not fail startup when signature differs");
        assertTrue(inject.cancellable());
        assertEquals(List.of(expectedDescriptor), List.of(inject.method()));
        assertEquals(1, inject.at().length);
        assertEquals(RETURN_IDLE_CREDIT, inject.at()[0].target());
    }
}
