package com.appliedenhancements.runtime;

import appeng.crafting.CraftingTreeNode;
import com.appliedenhancements.api.AelisExactRequest;

/** Calculation-thread quantity context. Submitted quantities are inactive until the planner API uses them. */
public final class ExactRequestScope implements AutoCloseable {
    private static final ThreadLocal<ExactRequestScope> CURRENT = new ThreadLocal<>();
    private final ExactRequestScope previous = CURRENT.get();
    private final AelisExactRequest request;
    private final CraftingTreeNode submittedRoot;
    private boolean applied;

    public ExactRequestScope(AelisExactRequest request) {
        this(request, null);
    }

    private ExactRequestScope(AelisExactRequest request, CraftingTreeNode submittedRoot) {
        this.request = request;
        this.submittedRoot = submittedRoot;
        CURRENT.set(this);
    }

    public static ExactRequestScope submitted(CraftingTreeNode root, AelisExactRequest request) {
        return new ExactRequestScope(request, root);
    }

    public static AelisExactRequest current() {
        var scope = CURRENT.get();
        return scope != null && scope.submittedRoot == null ? scope.request : null;
    }

    public static ExactRequestScope matchingSubmission(CraftingTreeNode root, long amount) {
        if (root == null || amount != Long.MAX_VALUE) return null;
        var scope = CURRENT.get();
        return scope != null && scope.submittedRoot == root ? scope : null;
    }

    public AelisExactRequest request() {
        return request;
    }

    public void markApplied() {
        applied = true;
    }

    public static AelisExactRequest appliedSubmission() {
        var scope = CURRENT.get();
        return scope != null && scope.applied ? scope.request : null;
    }

    @Override
    public void close() {
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
    }
}
