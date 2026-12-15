package com.github.appliedenhancements.integration.ae2;

import appeng.api.stacks.AEKey;
import com.appliedenhancements.runtime.AelisPlanningLog;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class CraftingCalculationProgressHandle {
    private volatile long generation;

    private volatile Future<?> future;
    private AEKey target;
    private BigInteger amount;
    private boolean logged;

    private final long startedAtNanos = System.nanoTime();
    private final AtomicBoolean terminal = new AtomicBoolean();
    private final AtomicLong processedSteps = new AtomicLong();
    private final AtomicLong discoveredNodes = new AtomicLong();
    private final AtomicLong completedUnits = new AtomicLong();

    private volatile CraftingCalculationProgressPhase phase =
            CraftingCalculationProgressPhase.QUEUED;
    private volatile AelisCalculationPath path = AelisCalculationPath.AE2_NATIVE;
    private volatile long totalUnits = -1;
    private volatile long finishedElapsedNanos = -1;
    private volatile int attempt;
    private volatile boolean simulation;

    public synchronized void received(long generation) {
        if (generation <= 0) throw new IllegalArgumentException("generation must be positive");
        this.generation = generation;
    }

    public void bind(Future<?> future) {
        this.future = future;
    }

    public boolean owns(Future<?> future) {
        return future != null && this.future == future;
    }

    public void cancelFuture() {
        var task = future;
        if (task != null && !task.isDone()) task.cancel(true);
    }

    public synchronized void requested(AEKey target, BigInteger amount) {
        this.target = target;
        this.amount = amount;
    }

    public synchronized void beginCompatibility() {
        if (terminal.get()) return;
        path = AelisCalculationPath.AE2_FALLBACK;
        totalUnits = -1;
        phase = CraftingCalculationProgressPhase.AE2_CALCULATING;
    }

    public synchronized void deliveryFailed(Throwable failure) {
        if (logged || phase == CraftingCalculationProgressPhase.CANCELLED) return;
        logged = true;
        terminal.set(true);
        finishedElapsedNanos = elapsedNanos();
        phase = CraftingCalculationProgressPhase.FAILED;
        Throwable cause = failure instanceof ExecutionException && failure.getCause() != null
                ? failure.getCause() : failure;
        AelisPlanningLog.error("Crafting calculation failed for {} x{} using {}", target, logAmount(amount), path, cause);
    }

    static String logAmount(BigInteger value) {
        if (value == null || value.bitLength() <= 256) return String.valueOf(value);
        return new BigDecimal(value, MathContext.DECIMAL64).stripTrailingZeros().toString();
    }

    public CraftingCalculationProgressHandle(long generation) {
        if (generation <= 0) {
            throw new IllegalArgumentException("generation must be positive");
        }
        this.generation = generation;
    }

    public long generation() {
        return generation;
    }

    public synchronized void waitingForSlot() {
        setPhase(CraftingCalculationProgressPhase.WAITING_SLOT);
    }

    public synchronized void beginAttempt(boolean simulation) {
        if (terminal.get()) {
            return;
        }
        this.simulation = simulation;
        this.attempt++;
        this.completedUnits.set(0);
        this.totalUnits = -1;
        this.phase = CraftingCalculationProgressPhase.PREPARING;
    }

    public synchronized void beginAelisCompilation() {
        if (terminal.get()) {
            return;
        }
        this.path = AelisCalculationPath.AELIS;
        this.completedUnits.set(0);
        this.totalUnits = -1;
        this.phase = CraftingCalculationProgressPhase.AELIS_COMPILING;
    }

    public synchronized void beginAelisExecution(long totalUnits) {
        if (terminal.get()) {
            return;
        }
        this.path = AelisCalculationPath.AELIS;
        this.completedUnits.set(0);
        this.totalUnits = Math.max(-1, totalUnits);
        this.phase = CraftingCalculationProgressPhase.AELIS_EXECUTING;
    }

    public synchronized void beginAe2(AelisCalculationPath path) {
        if (terminal.get()) {
            return;
        }
        if (path != AelisCalculationPath.AE2_NATIVE
                && path != AelisCalculationPath.AE2_FALLBACK) {
            throw new IllegalArgumentException("AE2 progress requires a native or fallback path");
        }
        this.path = path;
        this.completedUnits.set(0);
        this.totalUnits = -1;
        this.phase = CraftingCalculationProgressPhase.AE2_CALCULATING;
    }

    public synchronized void beginBuildingPlan() {
        setPhase(CraftingCalculationProgressPhase.BUILDING_PLAN);
    }

    public void nodeDiscovered() {
        if (!terminal.get()) {
            discoveredNodes.incrementAndGet();
        }
    }

    public void workStep() {
        if (!terminal.get()) {
            processedSteps.incrementAndGet();
        }
    }

    public void executionStep() {
        if (!terminal.get()) {
            processedSteps.incrementAndGet();
            completedUnits.incrementAndGet();
        }
    }

    public synchronized void complete(AelisCalculationPath finalPath) {
        if (terminal.compareAndSet(false, true)) {
            this.path = finalPath == null ? this.path : finalPath;
            long total = this.totalUnits;
            if (total >= 0) {
                this.completedUnits.set(total);
            }
            this.finishedElapsedNanos = elapsedNanos();
            this.phase = CraftingCalculationProgressPhase.COMPLETED;
        }
    }

    public synchronized void cancel() {
        finishTerminal(CraftingCalculationProgressPhase.CANCELLED);
    }

    public synchronized void fail() {
        finishTerminal(CraftingCalculationProgressPhase.FAILED);
    }

    public boolean terminal() {
        return terminal.get();
    }

    public synchronized CraftingCalculationProgressSnapshot snapshot(long revision) {
        long total = totalUnits;
        long completed = Math.max(0, completedUnits.get());
        if (total >= 0) {
            completed = Math.min(completed, total);
        }
        long elapsedNanos = finishedElapsedNanos;
        if (elapsedNanos < 0) {
            elapsedNanos = elapsedNanos();
        }
        return new CraftingCalculationProgressSnapshot(
                generation,
                revision,
                phase,
                path,
                Math.max(0, processedSteps.get()),
                Math.max(0, discoveredNodes.get()),
                completed,
                total,
                Math.max(0, elapsedNanos / 1_000_000L),
                Math.max(0, attempt),
                simulation);
    }

    private void setPhase(CraftingCalculationProgressPhase phase) {
        if (!terminal.get()) {
            this.phase = phase;
        }
    }

    private void finishTerminal(CraftingCalculationProgressPhase terminalPhase) {
        if (terminal.compareAndSet(false, true)) {
            this.finishedElapsedNanos = elapsedNanos();
            this.phase = terminalPhase;
        }
    }

    private long elapsedNanos() {
        return Math.max(0, System.nanoTime() - startedAtNanos);
    }
}
