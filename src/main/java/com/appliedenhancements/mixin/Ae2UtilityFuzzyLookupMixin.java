package com.appliedenhancements.mixin;

import appeng.api.networking.IGridNode;
import appeng.me.service.helpers.NetworkCraftingProviders;
import com.appliedenhancements.runtime.Ae2UtilityTearCards;
import com.github.appliedenhancements.crafting.aelis.AelisTreeTraversal;
import java.util.List;
import java.util.Map;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/** AE2 Utility's additional fuzzy matches require a provider with an effective tear card. */
@Mixin(value = NetworkCraftingProviders.class, priority = 900, remap = false)
public abstract class Ae2UtilityFuzzyLookupMixin {
    @Shadow @Final private Map<IGridNode, ?> craftingProviders;
    @Shadow @Final private List<?> globalProviders;

    @Unique
    private boolean appliedenhancements$mayMatchTearCard() {
        var computation = AelisTreeTraversal.Calculation.ACTIVE.get();
        return computation == null || computation.aelis$mayHaveTearCard(this, () ->
                Ae2UtilityTearCards.mayHaveCard(craftingProviders.values())
                        || Ae2UtilityTearCards.mayHaveCard(globalProviders));
    }
}
