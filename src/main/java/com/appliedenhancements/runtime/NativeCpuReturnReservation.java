package com.appliedenhancements.runtime;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;

/** Makes a native cycle job's expected returns visible while its provider is accepting the inputs. */
public final class NativeCpuReturnReservation {
    private NativeCpuReturnReservation() {}

    public static boolean fits(KeyCounter waiting, KeyCounter outputs, KeyCounter containers) {
        for (var entry : outputs) {
            if (!fits(waiting.get(entry.getKey()), entry.getLongValue())) return false;
        }
        for (var entry : containers) {
            var key = entry.getKey();
            if (!fits(waiting.get(key) + outputs.get(key), entry.getLongValue())) return false;
        }
        return true;
    }

    private static boolean fits(long existing, long addition) {
        return existing >= 0 && addition >= 0 && existing <= Long.MAX_VALUE - addition;
    }

    /** Snapshot both counters since a provider integration may adjust the batch during the push. */
    public static KeyCounter reserve(KeyCounter waiting, KeyCounter outputs, KeyCounter containers) {
        if (!fits(waiting, outputs, containers)) return null;
        var reserved = new KeyCounter();
        reserved.addAll(outputs);
        reserved.addAll(containers);
        waiting.addAll(reserved);
        return reserved;
    }

    /**
     * Restore the native waiting list before AE2 posts the accepted batch. Returns that fit an
     * earlier obligation already settled it. Only the excess counts against this batch's posting.
     */
    public static KeyCounter release(KeyCounter waiting, KeyCounter reserved) {
        boolean settledEarly = false;
        for (var entry : reserved) {
            var key = entry.getKey();
            long outstanding = waiting.get(key);
            long amount = entry.getLongValue();
            if (outstanding > amount) {
                waiting.set(key, outstanding - amount);
            } else {
                waiting.remove(key);
            }
            long settled = Math.max(0, amount - outstanding);
            entry.setValue(settled);
            settledEarly |= settled > 0;
        }
        return settledEarly ? reserved : null;
    }

    /** Called for AE2's output and container postings, including when they share a key. */
    public static long remainingToPost(KeyCounter settled, AEKey key, long amount) {
        if (settled == null) return amount;
        long credit = Math.min(settled.get(key), amount);
        if (credit > 0) settled.remove(key, credit);
        return amount - credit;
    }
}
