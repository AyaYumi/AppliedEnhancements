package com.appliedenhancements.runtime;

import appeng.api.crafting.IPatternDetails;
import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/** Reconciles a planning-time batch rewrite with the authoritative exact task ledger. */
public final class ExactScaledTaskReconciliation {
    private static final BigInteger WINDOW = BigInteger.valueOf(Long.MAX_VALUE - 1);

    private ExactScaledTaskReconciliation() {}

    public record Result(Map<IPatternDetails, Long> projected,
            Map<IPatternDetails, BigInteger> exact) {}

    record ScaledTask(IPatternDetails original, BigInteger multiplier) {
        ScaledTask(IPatternDetails original, long multiplier) {
            this(original, BigInteger.valueOf(multiplier));
        }
    }

    public static Result reconcile(Map<IPatternDetails, Long> projected,
            Map<IPatternDetails, BigInteger> exact) {
        return reconcile(projected, exact, pattern -> resolve(pattern, exact));
    }

    static Result reconcile(Map<IPatternDetails, Long> projected,
            Map<IPatternDetails, BigInteger> exact,
            Function<IPatternDetails, ScaledTask> resolver) {
        try { return reconcileKnown(projected, exact, resolver); }
        catch (RuntimeException | LinkageError unavailable) { return originalTasks(exact); }
    }

    private static Result reconcileKnown(Map<IPatternDetails, Long> projected,
            Map<IPatternDetails, BigInteger> exact,
            Function<IPatternDetails, ScaledTask> resolver) {
        // An already reconciled plan must retain both its batch and remainder tasks.
        if (exact.isEmpty() || exact.keySet().equals(projected.keySet())) {
            return new Result(projected, exact);
        }
        var chosen = new LinkedHashMap<IPatternDetails, IPatternDetails>();
        var scales = new LinkedHashMap<IPatternDetails, BigInteger>();
        var mapped = new java.util.HashSet<IPatternDetails>();
        var external = new java.util.HashSet<IPatternDetails>();
        var batches = new LinkedHashMap<IPatternDetails, Map<IPatternDetails, BigInteger>>();
        for (var candidate : projected.keySet()) {
            if (exact.containsKey(candidate)) continue;
            var scaled = resolver.apply(candidate);
            if (scaled == null || scaled.original() == null || scaled.multiplier() == null
                    || scaled.multiplier().signum() <= 0) return originalTasks(exact);
            var original = findOriginal(exact, scaled.original());
            if (original == null) return originalTasks(exact);
            mapped.add(candidate);
            batches.computeIfAbsent(original, ignored -> new LinkedHashMap<>()).put(candidate, scaled.multiplier());
            if (SmartDoublingPatternAccess.isExternallyManaged(candidate)) external.add(original);
            if (scaled.multiplier().compareTo(scales.getOrDefault(original, BigInteger.ZERO)) > 0) {
                chosen.put(original, candidate);
                scales.put(original, scaled.multiplier());
            }
        }
        if (chosen.isEmpty()) return originalTasks(exact);

        // An unrecognized rewrite falls back to the authoritative original tasks.
        for (var candidate : projected.keySet()) {
            if (!exact.containsKey(candidate) && !mapped.contains(candidate)) {
                return originalTasks(exact);
            }
        }
        var corrected = new LinkedHashMap<>(exact);
        chosen.forEach((original, batch) -> {
            var amount = corrected.remove(original);
            if (amount == null || amount.signum() <= 0) {
                return;
            }
            if (external.contains(original)) {
                // Keep the native provider split and wrapper identity when it conserves the exact work.
                var nativeTasks = new LinkedHashMap<>(batches.get(original));
                if (projected.containsKey(original)) nativeTasks.put(original, BigInteger.ONE);
                BigInteger nativeWork = BigInteger.ZERO;
                for (var task : nativeTasks.entrySet()) {
                    var pushes = projected.get(task.getKey());
                    if (pushes != null && pushes > 0) {
                        nativeWork = nativeWork.add(BigInteger.valueOf(pushes).multiply(task.getValue()));
                    }
                }
                if (nativeWork.equals(amount)) {
                    nativeTasks.forEach((pattern, scale) -> corrected.put(pattern, BigInteger.valueOf(projected.get(pattern))));
                    return;
                }
                // Repair a mismatched or saturated projection from the exact original demand.
                // Retain the native wrapper and represent its final remainder separately.
            }
            var parts = amount.divideAndRemainder(scales.get(original));
            if (parts[0].signum() > 0) corrected.put(batch, parts[0]);
            // A smaller final batch uses the original pattern; no new encoded pattern or rounding.
            if (parts[1].signum() > 0) corrected.put(original, parts[1]);
        });
        var windows = new LinkedHashMap<IPatternDetails, Long>();
        corrected.forEach((pattern, amount) -> {
            if (amount == null || amount.signum() <= 0) {
                return;
            }
            windows.put(pattern, amount.min(WINDOW).longValueExact());
        });
        return new Result(Map.copyOf(windows), Map.copyOf(corrected));
    }

    private static Result originalTasks(Map<IPatternDetails, BigInteger> exact) {
        var tasks = new LinkedHashMap<IPatternDetails, BigInteger>();
        var windows = new LinkedHashMap<IPatternDetails, Long>();
        exact.forEach((pattern, amount) -> {
            if (pattern != null && amount != null && amount.signum() > 0) {
                tasks.put(pattern, amount);
                windows.put(pattern, amount.min(WINDOW).longValueExact());
            }
        });
        return new Result(Map.copyOf(windows), Map.copyOf(tasks));
    }

    private static IPatternDetails findOriginal(Map<IPatternDetails, BigInteger> exact,
            IPatternDetails original) {
        if (exact.containsKey(original)) return original;
        if (SmartDoublingPatternAccess.isExternallyManaged(original)) return null;
        var definition = original.getDefinition();
        if (definition == null) return null;
        IPatternDetails found = null;
        for (var pattern : exact.keySet()) {
            if (readScale(pattern) != null || SmartDoublingPatternAccess.isExternallyManaged(pattern)) continue;
            if (definition.equals(pattern.getDefinition())) {
                if (found != null) return null;
                found = pattern;
            }
        }
        return found;
    }

    private static ScaledTask resolve(IPatternDetails pattern, Map<IPatternDetails, BigInteger> exact) {
        var current = pattern;
        var multiplier = BigInteger.ONE;
        var visited = new java.util.IdentityHashMap<IPatternDetails, Boolean>();
        while (current != null && visited.put(current, Boolean.TRUE) == null) {
            var scale = readScale(current);
            if (scale == null) {
                if (current == pattern) return null;
                var original = findOriginal(exact, current);
                return original == null ? null : new ScaledTask(original, multiplier);
            }
            if (scale.original() == null || scale.multiplier() == null || scale.multiplier().signum() <= 0) return null;
            multiplier = multiplier.multiply(scale.multiplier());
            current = scale.original();
            // Exact counts are pushes of this task layer, including any inner wrapper.
            if (exact.containsKey(current)) return new ScaledTask(current, multiplier);
        }
        return null;
    }

    private static ScaledTask readScale(IPatternDetails pattern) {
        var scale = SmartDoublingPatternAccess.resolve(pattern);
        if (scale != null) return new ScaledTask(scale.original(), scale.multiplier());
        if (pattern instanceof com.github.appliedenhancements.integration.ae2.AelisScaledPattern) {
            throw new IllegalStateException("Unreadable Applied scaled crafting task");
        }
        return null;
    }
}
