package com.foodnotfound.search;

/** Provisional default order for relaxing optional search preferences. */
public final class RelaxationPolicy {
    /** Provisional default: RATING → BUDGET → ZONE. Hard constraints stay fixed. */
    // TODO(owner): The owner may change this provisional default order.
    public static final String[] RELAX_ORDER = {"RATING", "BUDGET", "ZONE"};
    private RelaxationPolicy() { }
}
