package com.appliedenhancements.mixin;

import appeng.api.networking.crafting.ICraftingProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "appeng.me.service.helpers.NetworkCraftingProviders$ProviderState", remap = false)
public interface CraftingProviderStateAccessor {
    @Accessor("provider")
    ICraftingProvider aelis$provider();
}
