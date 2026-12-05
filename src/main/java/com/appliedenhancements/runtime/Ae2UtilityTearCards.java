package com.appliedenhancements.runtime;

import com.appliedenhancements.mixin.CraftingProviderStateAccessor;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;

/** Reads the optional addon's effective card, including cards supplied through its feature cache. */
public final class Ae2UtilityTearCards {
    private static final MethodHandle EFFECTIVE_CARD = findReader();

    private Ae2UtilityTearCards() {}

    private static MethodHandle findReader() {
        // The proof applies to 1.8.1's two tear-card-only fuzzy callbacks.
        var mod = ModList.get().getModContainerById("ae2utility");
        if (mod.isEmpty() || !"1.8.1".equals(mod.get().getModInfo().getVersion().toString())) return null;
        try {
            var access = Class.forName("com.lhy.ae2utility.integration.ae2.NbtTearLogicAccess");
            return MethodHandles.lookup().findVirtual(access, "ae2utility$getEffectiveTearCardStack",
                    MethodType.methodType(ItemStack.class));
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return null;
        }
    }

    public static boolean mayHaveCard(Iterable<?> mounted) {
        if (EFFECTIVE_CARD == null) return true;
        var access = EFFECTIVE_CARD.type().parameterType(0);
        for (var state : mounted) {
            var provider = ((CraftingProviderStateAccessor) state).aelis$provider();
            if (access.isInstance(provider)) {
                try {
                    if (!((ItemStack) EFFECTIVE_CARD.invoke(provider)).isEmpty()) return true;
                } catch (Error failure) {
                    throw failure;
                } catch (Throwable unavailable) {
                    return true;
                }
            }
        }
        return false;
    }
}
