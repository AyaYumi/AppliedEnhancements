package com.appliedenhancements.api;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingProvider;
import com.appliedenhancements.runtime.SmartDoublingPatternAccess;
import com.github.appliedenhancements.integration.ae2.AelisScaledPattern;
import java.util.Objects;
import java.util.Optional;

/** Read-only native smart-doubling classification and historical Applied wrapper access. */
public final class AelisSmartDoublingApi {
    private AelisSmartDoublingApi() {}

    /**
     * Reads one historical Applied AelisScaledPattern layer using the existing scale resolver.
     * Returns empty for null, other patterns or externally managed patterns.
     * An unreadable Applied layer throws so saved work cannot resume with a wrong count.
     * The caller handles nested layers and multiplies task counts by each layer's multiplier.
     * This query remains available while AELIS integration is disabled.
     *
     * @since 1.2.0
     */
    public static Optional<Scale> readAppliedScale(IPatternDetails pattern) {
        if (!(pattern instanceof AelisScaledPattern)
                || SmartDoublingPatternAccess.isExternallyManaged(pattern)) {
            return Optional.empty();
        }
        var scale = SmartDoublingPatternAccess.resolve(pattern);
        if (scale == null) throw new IllegalStateException("Unreadable Applied scaled crafting task");
        return Optional.of(new Scale(scale.original(), scale.multiplier()));
    }

    /**
     * Read-only view of one wrapper layer. The positive multiplier is relative to original.
     *
     * @since 1.2.0
     */
    public record Scale(IPatternDetails original, long multiplier) {
        public Scale {
            Objects.requireNonNull(original, "original");
            if (multiplier <= 0) {
                throw new IllegalArgumentException("Multiplier must be positive");
            }
        }
    }

    /** True for an existing external batch or a pattern whose native doubling is enabled. */
    public static boolean isExternallyManaged(IPatternDetails pattern) {
        return pattern != null && SmartDoublingPatternAccess.isExternallyManaged(pattern);
    }

    /** True for a provider advertising the optional Useless smart-doubling contract. */
    public static boolean isExternallyManagedProvider(ICraftingProvider provider) {
        return provider != null && SmartDoublingPatternAccess.isExternallyManagedProvider(provider);
    }
}
