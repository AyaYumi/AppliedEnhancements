package com.appliedenhancements.runtime;

/** Marks native subrequests whose missing ingredients belong to a disposable AELIS simulation. */
public final class CraftingPlannerIntervention {
    private static final ThreadLocal<Scope> ACTIVE = new ThreadLocal<>();
    private CraftingPlannerIntervention() {
    }

    /** A native subrequest is contributing to a disposable AELIS simulation state. */
    public static boolean stagesMissing() {
        return ACTIVE.get() != null;
    }

    /** The planner publishes missing items only after its inventory transaction commits. */
    public static Scope openPlanning() {
        return new Scope();
    }

    public static final class Scope implements AutoCloseable {
        private final Scope previous = ACTIVE.get();
        private final Thread owner = Thread.currentThread();
        private boolean closed;

        private Scope() {
            ACTIVE.set(this);
        }

        @Override public void close() {
            if (closed) return;
            if (Thread.currentThread() != owner) return;
            closed = true;
            if (ACTIVE.get() != this) return;
            var next = previous;
            while (next != null && next.closed) next = next.previous;
            if (next == null) ACTIVE.remove(); else ACTIVE.set(next);
        }
    }
}
