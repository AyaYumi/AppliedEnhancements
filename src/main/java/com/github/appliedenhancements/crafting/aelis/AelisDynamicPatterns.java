package com.github.appliedenhancements.crafting.aelis;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.crafting.CraftingTreeNode;
import appeng.crafting.CraftingTreeProcess;
import com.github.appliedenhancements.integration.ae2.AelisCraftingTreeNodeBridge;
import com.github.appliedenhancements.integration.ae2.AelisCraftingTreeProcessBridge;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.IdentityHashMap;

/**
 * Compatibility helpers for third-party patterns whose inputs and outputs are
 * synthesized dynamically from the live {@link CraftingTreeNode#request} amount
 * (for example AppliedE's item {@code TransmutationPattern}).
 */
public final class AelisDynamicPatterns {
    private static final String APPLIEDE_TRANSMUTATION_PATTERN =
            "gripe._90.appliede.me.misc.TransmutationPattern";
    private static final String SINGLE_BOUNDARY_PREFIX = "dynamic_single_request_pattern:";
    private static final String MULTI_BOUNDARY_PREFIX = "dynamic_request_pattern:";

    /** Marker for test doubles or opted-in patterns that mutate per request(). */
    public interface DynamicRequestPattern {
    }

    /** Internal hint implemented by planner wrappers to route fallbacks to native request(). */
    public interface FallbackHint {
        boolean aelis$sawDynamicRequestPattern();
    }

    private AelisDynamicPatterns() {
    }

    public static boolean isDynamicRequestPattern(IPatternDetails details) {
        if (details == null) {
            return false;
        }
        if (details instanceof DynamicRequestPattern) {
            return true;
        }
        if (!APPLIEDE_TRANSMUTATION_PATTERN.equals(details.getClass().getName())) {
            return false;
        }
        try {
            GenericStack primary = details.getPrimaryOutput();
            // AppliedE's CraftingTreeNodeMixin replaces item TransmutationPatterns
            // using the requestedAmount captured in CraftingTreeNode.request().
            // Tier conversion patterns (EMC^n -> 10^12 EMC^(n-1)) output EMCKey
            // and remain static.
            return primary == null || primary.what() instanceof AEItemKey;
        } catch (RuntimeException exception) {
            return true;
        }
    }

    public static boolean hasDynamicRequestPattern(ICraftingService service, AEKey key) {
        return classifyDynamicRequestBoundary(service, key) != null;
    }

    public static String classifyDynamicRequestBoundary(ICraftingService service, AEKey key) {
        if (service == null || key == null) {
            return null;
        }
        Collection<IPatternDetails> patterns;
        try {
            patterns = service.getCraftingFor(key);
        } catch (RuntimeException exception) {
            return null;
        }
        if (patterns == null || patterns.isEmpty()) {
            return null;
        }
        IPatternDetails matched = null;
        for (IPatternDetails details : patterns) {
            if (isDynamicRequestPattern(details)) {
                matched = details;
                break;
            }
        }
        if (matched == null) {
            return null;
        }
        String prefix = patterns.size() == 1 ? SINGLE_BOUNDARY_PREFIX : MULTI_BOUNDARY_PREFIX;
        return prefix + matched.getClass().getName();
    }

    public static boolean isSingleDynamicRequestBoundary(String barrierReason) {
        return barrierReason != null && barrierReason.startsWith(SINGLE_BOUNDARY_PREFIX);
    }

    public static boolean isDynamicRequestBoundary(String barrierReason) {
        return isSingleDynamicRequestBoundary(barrierReason)
                || (barrierReason != null && barrierReason.startsWith(MULTI_BOUNDARY_PREFIX));
    }

    public static boolean requiresNativeFallback(
            Object planner, String fallbackReason, ICraftingService service, CraftingTreeNode root) {
        if (planner instanceof FallbackHint hint && hint.aelis$sawDynamicRequestPattern()) {
            return true;
        }
        if (fallbackReason != null
                && (fallbackReason.contains(SINGLE_BOUNDARY_PREFIX)
                        || fallbackReason.contains(MULTI_BOUNDARY_PREFIX)
                        || fallbackReason.contains("dynamic_request_pattern"))) {
            return true;
        }
        if (root instanceof AelisCraftingTreeNodeBridge bridge
                && hasDynamicRequestPattern(service, bridge.molecularmanipulator$getWhat())) {
            return true;
        }
        return false;
    }

    public static void clearDynamicRequestProcesses(AelisCraftingTreeNodeBridge node) {
        if (node == null) {
            return;
        }
        var processes = node.molecularmanipulator$getProcesses();
        if (processes == null) {
            return;
        }
        for (CraftingTreeProcess process : processes) {
            if (process instanceof AelisCraftingTreeProcessBridge processBridge
                    && isDynamicRequestPattern(processBridge.molecularmanipulator$getDetails())) {
                node.aelis$setProcesses(null);
                return;
            }
        }
    }

    public static void clearBuiltDynamicRequestProcesses(CraftingTreeNode root) {
        if (root == null) {
            return;
        }
        var pending = new ArrayDeque<CraftingTreeNode>();
        var visited = new IdentityHashMap<CraftingTreeNode, Boolean>();
        pending.addLast(root);
        while (!pending.isEmpty()) {
            CraftingTreeNode node = pending.removeFirst();
            if (visited.put(node, Boolean.TRUE) != null) {
                continue;
            }
            if (!(node instanceof AelisCraftingTreeNodeBridge bridge)) {
                continue;
            }
            var processes = bridge.molecularmanipulator$getProcesses();
            if (processes == null) {
                continue;
            }
            boolean hasDynamic = false;
            for (CraftingTreeProcess process : processes) {
                if (!(process instanceof AelisCraftingTreeProcessBridge processBridge)) {
                    continue;
                }
                if (isDynamicRequestPattern(processBridge.molecularmanipulator$getDetails())) {
                    hasDynamic = true;
                }
                var children = processBridge.molecularmanipulator$getChildNodes();
                if (children != null) {
                    pending.addAll(children.keySet());
                }
            }
            if (hasDynamic) {
                bridge.aelis$setProcesses(null);
            }
        }
    }
}
