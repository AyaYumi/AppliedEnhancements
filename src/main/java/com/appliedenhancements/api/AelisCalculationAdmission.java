package com.appliedenhancements.api;

/**
 * Read-only AELIS admission snapshot supplied by the CraftingCalculation mixin.
 * Read after the calculation constructor has returned. Later runtime setting
 * changes preserve this snapshot, and individual attempts can still fall back to AE2.
 *
 * @since 1.2.0
 */
public interface AelisCalculationAdmission {
    /** Returns whether this calculation was admitted to AELIS during construction. */
    boolean aelis$isAelisAdmitted();
}
