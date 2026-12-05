package com.github.appliedenhancements.crafting.aelis;

/** Bounds nested speculative solver calls and their isolated AE2 child inventories.
 * Ordinary dependency depth is handled by the transaction work stack. */
final class AelisRecursionGuard {
    static final int MAX_TRANSACTIONAL_DEPTH = 16;

    private static final ThreadLocal<Integer> TRANSACTIONAL_DEPTH =
            ThreadLocal.withInitial(() -> 0);

    private AelisRecursionGuard() {
    }

    static boolean tryEnterTransactional() {
        int depth = TRANSACTIONAL_DEPTH.get();
        if (depth >= MAX_TRANSACTIONAL_DEPTH) {
            return false;
        }
        TRANSACTIONAL_DEPTH.set(depth + 1);
        return true;
    }

    static void exitTransactional() {
        int depth = TRANSACTIONAL_DEPTH.get();
        if (depth <= 1) {
            TRANSACTIONAL_DEPTH.remove();
        } else {
            TRANSACTIONAL_DEPTH.set(depth - 1);
        }
    }

    static int currentTransactionalDepth() {
        return TRANSACTIONAL_DEPTH.get();
    }
}
