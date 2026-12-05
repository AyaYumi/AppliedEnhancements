package com.github.appliedenhancements.crafting.aelis;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Bounded integer demand solver for finite cyclic crafting graphs.
 *
 * <p>Edges point from a pattern output to its inputs. Tarjan condensation
 * turns the graph into a DAG. Each component is solved after all predecessor
 * demand has arrived. Candidate variants are visited lazily in their supplied
 * order; a complete selection uses topological propagation when acyclic or
 * monotone integer balance iteration otherwise, followed by a compressed
 * firing simulation to prove startup feasibility.</p>
 */
final class AelisCyclicDemandSolver<K, V> {
    private static final BigInteger ZERO = BigInteger.ZERO;
    private static final BigInteger ONE = BigInteger.ONE;
    private static final BigInteger LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE);

    record Input<K>(K key, BigInteger amount) {
        Input {
            Objects.requireNonNull(key, "key");
            requirePositive(amount, "input amount");
        }
    }

    record Variant<K, V>(V id, K output, BigInteger outputAmount,
            List<Input<K>> inputs) {
        Variant {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(output, "output");
            requirePositive(outputAmount, "output amount");
            inputs = inputs == null ? List.of() : List.copyOf(inputs);
        }
    }

    record Problem<K, V>(Map<K, List<Variant<K, V>>> variants,
            Map<K, BigInteger> demands, Map<K, BigInteger> available) {
        Problem {
            variants = copyVariants(variants, () -> {});
            demands = copyNonNegative(demands, "demand", () -> {});
            available = copyNonNegative(available, "available", () -> {});
        }
    }

    record Limits(int maxSccNodes, long maxSearchStates,
            long deadlineNanos, boolean exactAmounts) {
        Limits(int maxSccNodes, long maxSearchStates, long deadlineNanos) {
            this(maxSccNodes, maxSearchStates, deadlineNanos, false);
        }

        Limits {
            if (maxSccNodes <= 0 || maxSearchStates <= 0 || deadlineNanos <= 0) {
                throw new IllegalArgumentException("Invalid cyclic solver limits");
            }
        }
    }

    enum Failure {
        NONE,
        SCC_NODE_LIMIT,
        SEARCH_STATE_LIMIT,
        TIME_BUDGET,
        CANCELLED,
        NO_PRODUCER,
        NO_INTEGER_SOLUTION,
        BALANCE_UPDATE_LIMIT,
        LONG_RANGE_OVERFLOW
    }

    /** Surplus is what remains in the execution inventory after fulfilling demand. */
    record Plan<K, V>(Map<V, BigInteger> firings,
            Map<K, BigInteger> missing,
            Map<K, BigInteger> requiredAvailable,
            Map<K, BigInteger> minimumSeeds,
            Map<K, BigInteger> demands,
            Map<K, BigInteger> surplus,
            List<ScheduleStep<K, V>> executionSchedule,
            long exploredStates) {
        Plan {
            firings = Map.copyOf(firings);
            missing = Map.copyOf(missing);
            requiredAvailable = Map.copyOf(requiredAvailable);
            minimumSeeds = Map.copyOf(minimumSeeds);
            demands = Map.copyOf(demands);
            surplus = Map.copyOf(surplus);
            executionSchedule = List.copyOf(executionSchedule);
        }
    }

    record ScheduleStep<K, V>(
            V id,
            BigInteger firings,
            Map<K, BigInteger> inputsPerCraft,
            Set<K> selfReplenishingInputs) {
        ScheduleStep {
            Objects.requireNonNull(id, "id");
            requirePositive(firings, "schedule firings");
            inputsPerCraft = Map.copyOf(inputsPerCraft);
            selfReplenishingInputs = Set.copyOf(selfReplenishingInputs);
        }
    }

    record Result<K, V>(Plan<K, V> plan, Failure failure,
            long exploredStates) {
        boolean solved() {
            return plan != null && failure == Failure.NONE;
        }
    }

    /** One calculation's immutable recipe data and most recent traversal order. */
    static final class Model<K, V> {
        private final Map<K, List<Variant<K, V>>> variants;
        private Map<K, Set<K>> adjacency;
        private Topology<K> topology;
        private Set<V> cyclicMembers;

        private Model(Map<K, List<Variant<K, V>>> variants) {
            this.variants = variants;
        }

        static <K, V, E1 extends Exception, E2 extends Exception> Model<K, V> copyOf(
                Map<K, List<Variant<K, V>>> variants,
                AelisCyclicRegionDetector.Checkpoint<E1, E2> checkpoint) throws E1, E2 {
            return new Model<>(copyVariants(variants, checkpoint));
        }

        Map<K, List<Variant<K, V>>> variants() {
            return variants;
        }

        private Topology<K> topologyFor(Map<K, BigInteger> demands,
                Map<K, BigInteger> available) throws InterruptedException {
            var keys = new LinkedHashSet<K>();
            for (var group : List.of(demands.keySet(), available.keySet())) {
                for (K key : group) {
                    checkInterrupted();
                    keys.add(key);
                }
            }
            // Keep the previous solver's demand/stock-first ordering. It breaks
            // ties during seed scheduling, so a different order needs a new traversal.
            var startingKeys = List.copyOf(keys);
            if (topology != null && topology.startingKeys.equals(startingKeys)) {
                return topology;
            }
            if (adjacency == null) {
                adjacency = buildAdjacency(variants);
            }
            for (K key : adjacency.keySet()) {
                checkInterrupted();
                keys.add(key);
            }
            var components = tarjan(keys, adjacency);
            int[] componentOf = new int[keys.size()];
            var keyIndexes = indexKeys(keys);
            var largest = 0;
            for (int index = 0; index < components.size(); index++) {
                List<K> component = components.get(index);
                largest = Math.max(largest, component.size());
                for (K key : component) {
                    checkInterrupted();
                    componentOf[keyIndexes.get(key)] = index;
                }
            }
            var ordered = new ArrayList<Component<K>>(components.size());
            for (int index : componentTopologicalOrder(keys, components.size(), adjacency, componentOf, keyIndexes)) {
                checkInterrupted();
                var component = components.get(index);
                K first = component.get(0);
                ordered.add(new Component<>(component, component.size() > 1
                        || adjacency.getOrDefault(first, Set.of()).contains(first)));
            }
            topology = new Topology<>(startingKeys, List.copyOf(ordered), largest);
            return topology;
        }

        /** Called after a successful solve. Cycle membership is independent of traversal order. */
        Set<V> cyclicMembers() throws InterruptedException {
            checkInterrupted();
            if (cyclicMembers == null) {
                var members = new LinkedHashSet<V>();
                for (var component : topology.inOrder) {
                    checkInterrupted();
                    if (component.cyclic) {
                        AelisCyclicCraftingMembership.addComponentMembers(
                                variants, component.keys, members, AelisCyclicDemandSolver::checkInterrupted);
                    }
                }
                cyclicMembers = Collections.unmodifiableSet(members);
            }
            return cyclicMembers;
        }
    }

    private record Topology<K>(List<K> startingKeys, List<Component<K>> inOrder, int largestComponent) {
    }

    private record Component<K>(List<K> keys, boolean cyclic) {
    }

    private final Model<K, V> model;
    private final Limits limits;
    private long exploredStates;
    private boolean reachedBalanceUpdateLimit;
    private Failure stoppedBy = Failure.NONE;

    private AelisCyclicDemandSolver(Model<K, V> model, Limits limits) {
        this.model = model;
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    static <K, V> Result<K, V> solve(Problem<K, V> problem, Limits limits) {
        var solver = new AelisCyclicDemandSolver<>(new Model<>(problem.variants), limits);
        try {
            return solver.solveChecked(problem.demands, problem.available, null);
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            return solver.failed(Failure.CANCELLED);
        }
    }

    static <K, V> Result<K, V> solve(Model<K, V> model, Map<K, BigInteger> demands,
            Map<K, BigInteger> available, Limits limits) throws InterruptedException {
        checkInterrupted();
        var solver = new AelisCyclicDemandSolver<>(model, limits);
        return solver.solveChecked(
                copyNonNegative(demands, "demand", AelisCyclicDemandSolver::checkInterrupted),
                copyNonNegative(available, "available", AelisCyclicDemandSolver::checkInterrupted), null);
    }

    static <K, V> Result<K, V> solveWithStock(Model<K, V> model, Map<K, BigInteger> demands,
            Function<K, BigInteger> readStock, Limits limits) throws InterruptedException {
        var solver = new AelisCyclicDemandSolver<>(model, limits);
        return solver.solveChecked(demands, Map.of(), readStock);
    }

    private Result<K, V> solveChecked(Map<K, BigInteger> demands, Map<K, BigInteger> available,
            Function<K, BigInteger> readStock)
            throws InterruptedException {
        checkInterrupted();
        var result = solve(demands, available, readStock);
        checkInterrupted();
        return result;
    }

    private Result<K, V> solve(Map<K, BigInteger> requested, Map<K, BigInteger> knownStock,
            Function<K, BigInteger> readStock)
            throws InterruptedException {
        var topology = model.topologyFor(requested, knownStock);
        if (topology.largestComponent > limits.maxSccNodes) {
            return failed(Failure.SCC_NODE_LIMIT);
        }

        var demands = new LinkedHashMap<K, BigInteger>(requested);
        var firings = new LinkedHashMap<V, BigInteger>();
        var missing = new LinkedHashMap<K, BigInteger>();
        var requiredAvailable = new LinkedHashMap<K, BigInteger>();
        var minimumSeeds = new LinkedHashMap<K, BigInteger>();
        var surplus = new LinkedHashMap<K, BigInteger>();
        var cyclicSchedules = new ArrayList<List<ScheduleStep<K, V>>>();
        var available = readStock == null ? knownStock : new HashMap<K, BigInteger>();

        for (var part : topology.inOrder) {
            if (!checkpoint()) {
                return failed(stoppedBy);
            }
            List<K> component = part.keys;
            boolean demanded = component.stream().anyMatch(
                    key -> positive(demands.get(key)));
            if (!demanded) {
                continue;
            }
            // All upstream consumers have now contributed their demand. Only a reached
            // component needs stock, including its other members that can start the cycle.
            if (readStock != null) {
                for (K key : component) {
                    checkInterrupted();
                    available.put(key, readStock.apply(key));
                }
            }
            boolean hasProducer = component.stream().anyMatch(
                    key -> !model.variants.getOrDefault(key, List.of()).isEmpty());
            if (!hasProducer) {
                // A material without a producer has no outgoing edges and is a singleton.
                K key = component.getFirst();
                BigInteger demand = demands.get(key);
                BigInteger reserved = demand.min(value(available, key));
                if (reserved.signum() > 0) {
                    requiredAvailable.put(key, reserved);
                }
                BigInteger shortage = demand.subtract(reserved);
                if (shortage.signum() > 0) {
                    missing.put(key, shortage);
                }
                continue;
            }

            ComponentPlan<K, V> componentPlan = solveComponent(
                    component, available, demands);
            if (componentPlan == null) {
                if (stoppedBy != Failure.NONE) return failed(stoppedBy);
                return failed(reachedBalanceUpdateLimit
                        ? Failure.BALANCE_UPDATE_LIMIT : Failure.NO_INTEGER_SOLUTION);
            }
            mergePositive(firings, componentPlan.firings);
            missing.putAll(componentPlan.missing);
            requiredAvailable.putAll(componentPlan.requiredAvailable);
            surplus.putAll(componentPlan.surplus);
            if (part.cyclic && !componentPlan.executionSchedule.isEmpty()) {
                minimumSeeds.putAll(componentPlan.minimumSeeds);
                cyclicSchedules.add(componentPlan.executionSchedule);
            }
            for (var entry : componentPlan.externalDemands.entrySet()) {
                demands.merge(entry.getKey(), entry.getValue(), BigInteger::add);
            }
        }

        if (!limits.exactAmounts && (firings.values().stream().anyMatch(value -> value.compareTo(LONG_MAX) > 0)
                || missing.values().stream().anyMatch(value -> value.compareTo(LONG_MAX) > 0)
                || demands.values().stream().anyMatch(value -> value.compareTo(LONG_MAX) > 0)
                || cyclicSchedules.stream().flatMap(List::stream)
                        .anyMatch(step -> step.firings.compareTo(LONG_MAX) > 0))) {
            return failed(Failure.LONG_RANGE_OVERFLOW);
        }

        var executionSchedule = new ArrayList<ScheduleStep<K, V>>();
        for (int index = cyclicSchedules.size() - 1; index >= 0; index--) {
            executionSchedule.addAll(cyclicSchedules.get(index));
        }

        return new Result<>(
                new Plan<>(firings, missing, requiredAvailable, minimumSeeds,
                        demands, surplus, executionSchedule, exploredStates),
                Failure.NONE, exploredStates);
    }

    private ComponentPlan<K, V> solveComponent(List<K> component,
            Map<K, BigInteger> available, Map<K, BigInteger> accumulatedDemands) throws InterruptedException {
        reachedBalanceUpdateLimit = false;
        int size = component.size();
        var choices = new ArrayList<List<Variant<K, V>>>(size);
        var initialRequired = new BigInteger[size];
        for (int index = 0; index < size; index++) {
            checkInterrupted();
            K key = component.get(index);
            initialRequired[index] = value(accumulatedDemands, key).subtract(value(available, key));
            List<Variant<K, V>> variants = model.variants.getOrDefault(key, List.of());
            if (variants.isEmpty() && initialRequired[index].signum() > 0) {
                stoppedBy = Failure.NO_PRODUCER;
                return null;
            }
            choices.add(variants);
        }
        var indexes = indexKeys(component);
        var indexedVariants = new ArrayList<IdentityHashMap<Variant<K, V>, IndexedVariant>>(size);
        for (int index = 0; index < size; index++) {
            indexedVariants.add(new IdentityHashMap<>());
        }
        @SuppressWarnings("unchecked")
        Variant<K, V>[] selected = (Variant<K, V>[]) new Variant<?, ?>[size];
        return searchSelections(component, choices, selected, new IndexedVariant[size], 0,
                available, accumulatedDemands, initialRequired, indexes, indexedVariants);
    }

    private ComponentPlan<K, V> searchSelections(
            List<K> component,
            List<List<Variant<K, V>>> choices,
            Variant<K, V>[] selected,
            IndexedVariant[] indexedSelection,
            int index,
            Map<K, BigInteger> available,
            Map<K, BigInteger> accumulatedDemands,
            BigInteger[] initialRequired,
            Map<K, Integer> indexes,
            List<IdentityHashMap<Variant<K, V>, IndexedVariant>> indexedVariants) throws InterruptedException {
        if (!checkpoint()) {
            return null;
        }
        if (index == selected.length) {
            return solveSelection(component, selected, indexedSelection, available, accumulatedDemands,
                    initialRequired, indexes);
        }
        if (choices.get(index).isEmpty()) {
            return searchSelections(component, choices, selected, indexedSelection, index + 1,
                    available, accumulatedDemands, initialRequired, indexes, indexedVariants);
        }
        var cache = indexedVariants.get(index);
        for (Variant<K, V> variant : choices.get(index)) {
            if (!checkpoint()) {
                return null;
            }
            var indexed = cache.get(variant);
            if (indexed == null) {
                indexed = indexVariant(variant, index, indexes);
                cache.put(variant, indexed);
            }
            // Other choices can add consumption, but cannot supply this key.
            // Existing stock already cannot meet demand, even before those inputs.
            if (indexed.effectiveOutput.signum() <= 0 && requiresNonGrowingOutput(
                    index, initialRequired, indexedSelection)) {
                continue;
            }
            selected[index] = variant;
            indexedSelection[index] = indexed;
            ComponentPlan<K, V> result = searchSelections(component, choices, selected, indexedSelection,
                    index + 1, available, accumulatedDemands, initialRequired, indexes, indexedVariants);
            if (result != null) {
                return result;
            }
            if (stoppedBy != Failure.NONE) {
                return null;
            }
        }
        return null;
    }

    /** Each already chosen producer must cover at least its initial deficit. Its
     * non-self inputs add unavoidable demand; later choices cannot supply this output. */
    private static boolean requiresNonGrowingOutput(int index, BigInteger[] initial, IndexedVariant[] prefix) {
        BigInteger required = initial[index];
        if (required.signum() > 0) return true;
        for (int i = 0; i < index; i++) {
            var producer = prefix[i];
            if (producer == null || initial[i].signum() <= 0 || producer.effectiveOutput.signum() <= 0) continue;
            for (var edge : producer.consumers) {
                if (edge.keyIndex == index) {
                    required = required.add(edge.amount.multiply(ceilDivide(initial[i], producer.effectiveOutput)));
                    if (required.signum() > 0) return true;
                }
            }
        }
        return false;
    }

    private ComponentPlan<K, V> solveSelection(
            List<K> component, Variant<K, V>[] selected, IndexedVariant[] indexedSelection,
            Map<K, BigInteger> available, Map<K, BigInteger> accumulatedDemands,
            BigInteger[] initialRequired, Map<K, Integer> indexes) throws InterruptedException {
        int size = component.size();
        var firings = new BigInteger[size];
        java.util.Arrays.fill(firings, ZERO);

        // Self-consumption is already subtracted from effectiveOutput.
        var required = initialRequired.clone();
        var effectiveOutput = new BigInteger[size];
        var consumers = new ArrayList<List<DemandEdge>>(size);
        var internalInputs = new ArrayList<List<DemandEdge>>(size);
        boolean checkAcyclic = size > 1;
        for (int index = 0; index < size; index++) {
            checkInterrupted();
            var indexed = indexedSelection[index];
            if (indexed == null) {
                consumers.add(List.of());
                internalInputs.add(List.of());
                continue;
            }
            effectiveOutput[index] = indexed.effectiveOutput;
            consumers.add(indexed.consumers);
            internalInputs.add(indexed.internalInputs);
            if (!indexed.effectiveOutput.equals(selected[index].outputAmount)) {
                checkAcyclic = false;
            }
        }
        int[] order = checkAcyclic ? selectionTopologicalOrder(consumers) : null;
        if (order != null) {
            for (int index : order) {
                if (effectiveOutput[index] == null) continue;
                if (!checkpoint()) return null;
                if (required[index].signum() <= 0) continue;
                BigInteger needed = ceilDivide(required[index], effectiveOutput[index]);
                if (!checkFiringRange(needed)) return null;
                firings[index] = needed;
                for (DemandEdge edge : consumers.get(index)) {
                    checkInterrupted();
                    int target = edge.keyIndex;
                    required[target] = required[target].add(edge.amount.multiply(needed));
                }
            }
        } else if (!propagateCyclicDemand(required, effectiveOutput, consumers, firings)) {
            return null;
        }

        // Net production minus required is the surplus after delivery. The
        // schedule starts and ends before any downstream delivery takes place.
        BigInteger[] endStock = required;
        for (int i = 0; i < size; i++) {
            checkInterrupted();
            BigInteger produced = firings[i].signum() == 0 ? ZERO : effectiveOutput[i].multiply(firings[i]);
            BigInteger surplus = produced.subtract(required[i]);
            if (surplus.signum() < 0) return null;
            endStock[i] = surplus.add(value(accumulatedDemands, component.get(i)));
        }

        SeedSchedule<K, V> seedSchedule = proveFiringSchedule(
                component, selected, firings, available, endStock, effectiveOutput, consumers, internalInputs);
        if (seedSchedule == null) {
            return null;
        }

        var firingMap = new LinkedHashMap<V, BigInteger>();
        var externalDemands = new LinkedHashMap<K, BigInteger>();
        var componentRequired = new LinkedHashMap<K, BigInteger>();
        var componentSeeds = new LinkedHashMap<K, BigInteger>();
        var componentSurplus = new LinkedHashMap<K, BigInteger>();
        for (int index = 0; index < size; index++) {
            Variant<K, V> variant = selected[index];
            BigInteger times = firings[index];
            if (variant == null || times.signum() == 0) {
                continue;
            }
            firingMap.merge(variant.id, times, BigInteger::add);
            for (Input<K> input : variant.inputs) {
                checkInterrupted();
                if (!indexes.containsKey(input.key)) {
                    externalDemands.merge(
                            input.key, input.amount.multiply(times), BigInteger::add);
                }
            }
        }
        for (K key : component) {
            checkInterrupted();
            BigInteger initial = value(available, key);
            BigInteger minimumDuringFirings = seedSchedule.minimumBalance.get(key);
            BigInteger afterDemand = seedSchedule.balance.get(key)
                    .subtract(value(accumulatedDemands, key));
            // Removing initial stock lowers the balance at every step. Include the
            // final delivery to downstream consumers when finding what can stay in ME.
            BigInteger unusedInitial = minimumDuringFirings.min(afterDemand);
            BigInteger reserved = initial.subtract(unusedInitial);
            if (reserved.signum() > 0) {
                componentRequired.put(key, reserved);
            }
            BigInteger seed = initial.subtract(minimumDuringFirings);
            if (seed.signum() > 0) {
                componentSeeds.put(key, seed);
            }
            BigInteger leftover = afterDemand.subtract(unusedInitial);
            if (leftover.signum() > 0) {
                componentSurplus.put(key, leftover);
            }
        }
        return new ComponentPlan<>(
                firingMap, seedSchedule.missing,
                componentRequired, componentSeeds,
                externalDemands, componentSurplus,
                seedSchedule.executionSchedule);
    }

    private static int[] selectionTopologicalOrder(List<List<DemandEdge>> consumers)
            throws InterruptedException {
        int size = consumers.size();
        var indegrees = new int[size];
        for (var edges : consumers) {
            checkInterrupted();
            for (var edge : edges) {
                checkInterrupted();
                indegrees[edge.keyIndex]++;
            }
        }
        // The order array also serves as Kahn's queue.
        var order = new int[size];
        int count = 0;
        for (int index = 0; index < size; index++) {
            if (indegrees[index] == 0) order[count++] = index;
        }
        for (int i = 0; i < count; i++) {
            checkInterrupted();
            for (var edge : consumers.get(order[i])) {
                checkInterrupted();
                if (--indegrees[edge.keyIndex] == 0) order[count++] = edge.keyIndex;
            }
        }
        return count == size ? order : null;
    }

    private boolean propagateCyclicDemand(BigInteger[] required, BigInteger[] effectiveOutput,
            List<List<DemandEdge>> consumers, BigInteger[] firings) throws InterruptedException {
        int size = required.length;
        var pending = new ArrayDeque<Integer>();
        var queued = new boolean[size];
        for (int index = 0; index < size; index++) {
            if (effectiveOutput[index] == null) continue;
            pending.addLast(index);
            queued[index] = true;
        }
        long updates = 0;
        long updateLimit = 256L * size * size;
        while (!pending.isEmpty()) {
            if (!checkpoint()) return false;
            if (updates == updateLimit) {
                // Leave this candidate undecided and continue with the next one.
                reachedBalanceUpdateLimit = true;
                return false;
            }
            updates++;
            int outputIndex = pending.removeFirst();
            queued[outputIndex] = false;
            if (required[outputIndex].signum() <= 0) continue;
            if (effectiveOutput[outputIndex].signum() <= 0) return false;
            BigInteger needed = ceilDivide(required[outputIndex], effectiveOutput[outputIndex]);
            if (needed.compareTo(firings[outputIndex]) <= 0) continue;
            if (!checkFiringRange(needed)) return false;
            BigInteger delta = needed.subtract(firings[outputIndex]);
            firings[outputIndex] = needed;
            for (DemandEdge edge : consumers.get(outputIndex)) {
                checkInterrupted();
                int target = edge.keyIndex;
                required[target] = required[target].add(edge.amount.multiply(delta));
                if (effectiveOutput[target] != null && !queued[target]) {
                    pending.addLast(target);
                    queued[target] = true;
                }
            }
        }
        return true;
    }

    private boolean checkFiringRange(BigInteger needed) {
        if (!limits.exactAmounts && needed.compareTo(LONG_MAX) > 0) {
            stoppedBy = Failure.LONG_RANGE_OVERFLOW;
            return false;
        }
        return true;
    }

    private SeedSchedule<K, V> proveFiringSchedule(
            List<K> component, Variant<K, V>[] selected,
            BigInteger[] totalFirings, Map<K, BigInteger> available, BigInteger[] endStock,
            BigInteger[] netOutput, List<List<DemandEdge>> inputs,
            List<List<DemandEdge>> internalInputs) throws InterruptedException {
        int size = component.size();
        BigInteger[] remaining = totalFirings.clone();
        var balance = new LinkedHashMap<K, BigInteger>();
        var minimumBalance = new LinkedHashMap<K, BigInteger>();
        var missing = new LinkedHashMap<K, BigInteger>();
        var executionSchedule = new ArrayList<ScheduleStep<K, V>>();
        for (K key : component) {
            balance.put(key, value(available, key));
            minimumBalance.put(key, value(available, key));
        }

        int unfinished = 0;
        for (var count : remaining) if (count.signum() > 0) unfinished++;
        ScheduleWindow<K> window = null;
        int windowSize = 1;
        while (unfinished > 0) {
            if (!checkpoint()) {
                return null;
            }
            // Short orders stay on the ordinary greedy path. Brent-style growing
            // windows need a single inventory snapshot even for a long transient.
            if (size > 1 && executionSchedule.size() >= 32 && (window == null
                    || executionSchedule.size() - window.start >= windowSize)) {
                windowSize = windowSize >= Integer.MAX_VALUE / 2 ? Integer.MAX_VALUE : windowSize * 2;
                window = new ScheduleWindow<>(executionSchedule.size(), component, balance, missing, remaining);
            }
            int selectedPattern = -1;
            BigInteger selectedBatch = ZERO;
            for (int pattern = 0; pattern < size; pattern++) {
                checkInterrupted();
                if (remaining[pattern].signum() <= 0 || selected[pattern] == null) {
                    continue;
                }
                BigInteger capacity = remaining[pattern];
                Variant<K, V> variant = selected[pattern];
                int limitingKey = -1;
                for (DemandEdge input : internalInputs.get(pattern)) {
                    checkInterrupted();
                    K key = component.get(input.keyIndex);
                    BigInteger inputAmount = input.amount;
                    if (key.equals(variant.output)
                            && variant.outputAmount.compareTo(inputAmount) >= 0
                            && value(balance, key).compareTo(inputAmount) >= 0) {
                        // The output is returned between firings, so one seed
                        // supports the entire remaining self-feedback batch.
                        continue;
                    }
                    var bound = value(balance, key).divide(inputAmount);
                    if (bound.compareTo(capacity) < 0) {
                        capacity = bound;
                        limitingKey = input.keyIndex;
                    }
                    if (capacity.signum() == 0) break;
                }
                // One fixed blocking input suffices for each skipped recipe; for
                // the chosen batch its tight input bound must stay fixed as well.
                if (window != null && limitingKey >= 0) window.fixed[limitingKey] = true;
                if (capacity.signum() > 0) {
                    selectedPattern = pattern;
                    selectedBatch = capacity;
                    break;
                }
            }

            if (selectedPattern < 0) {
                if (missing.isEmpty() && !executionSchedule.isEmpty()) {
                    // A previous batch may have spent a shared input another recipe needed.
                    // Prove the entire order from its end, not just the blocked suffix.
                    var reordered = scheduleBackwards(component, selected, totalFirings, endStock, netOutput,
                            inputs, internalInputs);
                    if (reordered != null || stoppedBy != Failure.NONE) return reordered;
                }
                BigInteger cheapest = null;
                for (int pattern = 0; pattern < size; pattern++) {
                    checkInterrupted();
                    if (remaining[pattern].signum() <= 0 || selected[pattern] == null) {
                        continue;
                    }
                    BigInteger deficit = ZERO;
                    for (DemandEdge input : internalInputs.get(pattern)) {
                        checkInterrupted();
                        K key = component.get(input.keyIndex);
                        BigInteger shortfall = input.amount.subtract(value(balance, key));
                        if (shortfall.signum() > 0) {
                            deficit = deficit.add(shortfall);
                            if (window != null) window.fixed[input.keyIndex] = true;
                        }
                    }
                    if (cheapest == null || deficit.compareTo(cheapest) < 0) {
                        cheapest = deficit;
                        selectedPattern = pattern;
                    }
                }
                if (selectedPattern < 0) {
                    stoppedBy = Failure.NO_INTEGER_SOLUTION;
                    return null;
                }
                for (DemandEdge input : internalInputs.get(selectedPattern)) {
                    checkInterrupted();
                    K key = component.get(input.keyIndex);
                    BigInteger shortfall = input.amount.subtract(value(balance, key));
                    if (shortfall.signum() > 0) {
                        balance.merge(key, shortfall, BigInteger::add);
                        missing.merge(key, shortfall, BigInteger::add);
                    }
                }
                selectedBatch = ONE;
            }

            Variant<K, V> variant = selected[selectedPattern];
            executionSchedule.add(scheduleStep(component, variant, selectedBatch, internalInputs.get(selectedPattern)));
            boolean outputApplied = false;
            for (DemandEdge input : internalInputs.get(selectedPattern)) {
                checkInterrupted();
                K key = component.get(input.keyIndex);
                BigInteger inputAmount = input.amount;
                if (key.equals(variant.output)
                        && variant.outputAmount.compareTo(inputAmount) >= 0) {
                    BigInteger afterFirstConsumption = value(balance, key)
                            .subtract(inputAmount);
                    minimumBalance.merge(
                            key, afterFirstConsumption, BigInteger::min);
                    balance.merge(
                            key,
                            variant.outputAmount.subtract(inputAmount)
                                    .multiply(selectedBatch),
                            BigInteger::add);
                    outputApplied = true;
                } else {
                    balance.merge(
                            key,
                            inputAmount.multiply(selectedBatch).negate(),
                            BigInteger::add);
                    minimumBalance.merge(
                            key, value(balance, key), BigInteger::min);
                }
            }
            if (!outputApplied) {
                balance.merge(
                        variant.output,
                        variant.outputAmount.multiply(selectedBatch),
                        BigInteger::add);
            }
            remaining[selectedPattern] =
                    remaining[selectedPattern].subtract(selectedBatch);
            if (remaining[selectedPattern].signum() == 0) {
                unfinished--;
                window = null;
                windowSize = 1;
            } else if (window != null) {
                BigInteger repeats = window.repetitions(component, balance, remaining);
                if (repeats.signum() > 0) {
                    var block = List.copyOf(executionSchedule.subList(window.start, executionSchedule.size()));
                    BigInteger batches = repeats.multiply(BigInteger.valueOf(block.size()));
                    // The CPU and NBT consume an ordered flat list. Charge every represented
                    // batch to the existing budget before allocating or publishing its steps.
                    long room = Math.min(limits.maxSearchStates - exploredStates,
                            Integer.MAX_VALUE - 8L - executionSchedule.size());
                    if (batches.compareTo(BigInteger.valueOf(room)) > 0) {
                        stoppedBy = Failure.SEARCH_STATE_LIMIT;
                        return null;
                    }
                    for (int r = repeats.intValueExact(); r > 0; r--) {
                        checkInterrupted();
                        if (System.nanoTime() > limits.deadlineNanos) {
                            stoppedBy = Failure.TIME_BUDGET;
                            return null;
                        }
                        executionSchedule.addAll(block);
                    }
                    window.advance(component, balance, missing, remaining, repeats);
                    // All prefix balances in later copies are at least those of the
                    // observed block, whose exact minimum is already accounted for.
                    exploredStates += batches.longValueExact();
                    window = null;
                    windowSize = 1;
                }
            }
        }
        return new SeedSchedule<>(missing, balance, minimumBalance, executionSchedule);
    }

    private static final class ScheduleWindow<K> {
        final int start;
        final boolean[] fixed;
        final BigInteger[] remaining;
        final Map<K, BigInteger> stock;
        final Map<K, BigInteger> missing;

        ScheduleWindow(int start, List<K> keys, Map<K, BigInteger> stock, Map<K, BigInteger> missing,
                BigInteger[] remaining) {
            this.start = start;
            this.stock = Map.copyOf(stock);
            this.missing = Map.copyOf(missing);
            this.remaining = remaining.clone();
            this.fixed = new boolean[keys.size()];
        }

        BigInteger repetitions(List<K> keys, Map<K, BigInteger> current, BigInteger[] left) {
            BigInteger repeats = null;
            for (int i = 0; i < left.length; i++) {
                K key = keys.get(i);
                int change = current.get(key).compareTo(stock.get(key));
                if (change < 0 || change > 0 && fixed[i]) return ZERO;
                var used = remaining[i].subtract(left[i]);
                if (used.signum() > 0) {
                    var count = left[i].subtract(ONE).divide(used);
                    repeats = repeats == null ? count : repeats.min(count);
                }
            }
            return repeats == null ? ZERO : repeats;
        }

        void advance(List<K> keys, Map<K, BigInteger> current, Map<K, BigInteger> shortages,
                BigInteger[] left, BigInteger repeats) {
            for (int i = 0; i < left.length; i++) {
                K key = keys.get(i);
                left[i] = left[i].subtract(remaining[i].subtract(left[i]).multiply(repeats));
                var delta = current.get(key).subtract(stock.get(key));
                if (delta.signum() != 0) current.merge(key, delta.multiply(repeats), BigInteger::add);
                var granted = value(shortages, key).subtract(value(missing, key));
                if (granted.signum() != 0) shortages.merge(key, granted.multiply(repeats), BigInteger::add);
            }
        }
    }

    /** For a fixed selection each key has only one producer. In reverse each recipe
     * consumes only its own output and restores its inputs, so undoing an affordable
     * batch cannot disable a different recipe. A full traversal is a forward witness
     * with the original inventory and firing counts, without any injected seed. */
    private SeedSchedule<K, V> scheduleBackwards(List<K> keys, Variant<K, V>[] selected,
            BigInteger[] firings, BigInteger[] endStock, BigInteger[] netOutput,
            List<List<DemandEdge>> inputs, List<List<DemandEdge>> internalInputs) throws InterruptedException {
        var remaining = firings.clone();
        var stock = endStock.clone();
        var minimum = endStock.clone();
        var steps = new ArrayList<ScheduleStep<K, V>>();
        int unfinished = 0;
        for (var count : firings) if (count.signum() > 0) unfinished++;
        while (unfinished != 0) {
            boolean advanced = false;
            for (int i = 0; i < remaining.length; i++) {
                if (!checkpoint()) return null;
                if (remaining[i].signum() == 0) continue;
                var variant = selected[i];
                var spare = stock[i].subtract(variant.outputAmount);
                if (spare.signum() < 0) continue;
                // Every fired variant has positive net output (see solveSelection).
                // Undoing the first craft needs the full output, not just its net gain.
                var count = remaining[i].min(ONE.add(spare.divide(netOutput[i])));
                stock[i] = stock[i].subtract(netOutput[i].multiply(count));
                // In forward order the lowest point is after the first self-input
                // withdrawal, before its output returns. Other inputs only rise in reverse.
                var selfInput = variant.outputAmount.subtract(netOutput[i]);
                minimum[i] = minimum[i].min(stock[i].subtract(selfInput));
                for (var edge : inputs.get(i)) {
                    checkInterrupted();
                    int key = edge.keyIndex;
                    stock[key] = stock[key].add(edge.amount.multiply(count));
                }
                steps.add(scheduleStep(keys, variant, count, internalInputs.get(i)));
                remaining[i] = remaining[i].subtract(count);
                if (remaining[i].signum() == 0) unfinished--;
                advanced = true;
            }
            if (!advanced) return null;
        }
        Collections.reverse(steps);
        var ending = new LinkedHashMap<K, BigInteger>();
        var floor = new LinkedHashMap<K, BigInteger>();
        for (int i = 0; i < keys.size(); i++) {
            ending.put(keys.get(i), endStock[i]);
            floor.put(keys.get(i), minimum[i]);
        }
        return new SeedSchedule<>(Map.of(), ending, floor, steps);
    }

    private static <K, V> ScheduleStep<K, V> scheduleStep(List<K> keys, Variant<K, V> variant,
            BigInteger count, List<DemandEdge> internalInputs) throws InterruptedException {
        var inputs = new LinkedHashMap<K, BigInteger>();
        for (DemandEdge input : internalInputs) {
            checkInterrupted();
            inputs.put(keys.get(input.keyIndex), input.amount);
        }
        var self = inputs.get(variant.output);
        return new ScheduleStep<>(variant.id, count, inputs,
                self != null && variant.outputAmount.compareTo(self) >= 0 ? Set.of(variant.output) : Set.of());
    }

    static void checkInterrupted() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
    }

    private boolean checkpoint() throws InterruptedException {
        checkInterrupted();
        exploredStates++;
        if (exploredStates > limits.maxSearchStates) {
            stoppedBy = Failure.SEARCH_STATE_LIMIT;
            return false;
        }
        if (System.nanoTime() > limits.deadlineNanos) {
            stoppedBy = Failure.TIME_BUDGET;
            return false;
        }
        return true;
    }

    private Result<K, V> failed(Failure failure) {
        return new Result<>(null, failure, exploredStates);
    }

    private static <K, V> Map<K, Set<K>> buildAdjacency(
            Map<K, List<Variant<K, V>>> variants) throws InterruptedException {
        var adjacency = new LinkedHashMap<K, Set<K>>();
        for (var entry : variants.entrySet()) {
            checkInterrupted();
            Set<K> edges = adjacency.computeIfAbsent(entry.getKey(), key -> new LinkedHashSet<>());
            for (Variant<K, V> variant : entry.getValue()) {
                checkInterrupted();
                for (Input<K> input : variant.inputs) {
                    checkInterrupted();
                    edges.add(input.key);
                    adjacency.computeIfAbsent(input.key, key -> new LinkedHashSet<>());
                }
            }
        }
        return adjacency;
    }

    private static <K> List<List<K>> tarjan(
            Collection<K> keys, Map<K, Set<K>> adjacency) throws InterruptedException {
        var state = new TarjanState<K>(adjacency);
        for (K key : keys) {
            checkInterrupted();
            if (!state.indexes.containsKey(key)) {
                state.visit(key);
            }
        }
        return List.copyOf(state.components);
    }

    private static <K> List<Integer> componentTopologicalOrder(
            Collection<K> keys, int componentCount, Map<K, Set<K>> adjacency,
            int[] componentOf, Map<K, Integer> keyIndexes) throws InterruptedException {
        var edges = new ArrayList<Set<Integer>>(componentCount);
        int[] indegrees = new int[componentCount];
        for (int index = 0; index < componentCount; index++) {
            edges.add(new LinkedHashSet<>());
        }
        for (K key : keys) {
            checkInterrupted();
            int from = componentOf[keyIndexes.get(key)];
            for (K targetKey : adjacency.getOrDefault(key, Set.of())) {
                checkInterrupted();
                int to = componentOf[keyIndexes.get(targetKey)];
                if (from != to && edges.get(from).add(to)) {
                    indegrees[to]++;
                }
            }
        }
        var queue = new ArrayDeque<Integer>();
        for (int index = 0; index < indegrees.length; index++) {
            if (indegrees[index] == 0) {
                queue.addLast(index);
            }
        }
        var order = new ArrayList<Integer>(componentCount);
        while (!queue.isEmpty()) {
            checkInterrupted();
            int component = queue.removeFirst();
            order.add(component);
            for (int target : edges.get(component)) {
                if (--indegrees[target] == 0) {
                    queue.addLast(target);
                }
            }
        }
        if (order.size() != componentCount) {
            throw new IllegalStateException("Condensed graph is not acyclic");
        }
        return order;
    }

    private static <K> Map<K, Integer> indexKeys(Collection<K> keys) throws InterruptedException {
        var indexes = new LinkedHashMap<K, Integer>();
        int index = 0;
        for (K key : keys) {
            checkInterrupted();
            indexes.put(key, index++);
        }
        return indexes;
    }

    private IndexedVariant indexVariant(Variant<K, V> variant, int outputIndex, Map<K, Integer> indexes)
            throws InterruptedException {
        BigInteger effectiveOutput = variant.outputAmount;
        var consumers = new ArrayList<DemandEdge>();
        // Component order determines the order used in the execution schedule.
        var combinedInputs = new TreeMap<Integer, BigInteger>();
        for (Input<K> input : variant.inputs) {
            checkInterrupted();
            Integer target = indexes.get(input.key);
            if (target == null) continue;
            combinedInputs.merge(target, input.amount, BigInteger::add);
            if (target == outputIndex) {
                effectiveOutput = effectiveOutput.subtract(input.amount);
            } else {
                consumers.add(new DemandEdge(target, input.amount));
            }
        }
        var internalInputs = new ArrayList<DemandEdge>(combinedInputs.size());
        for (var entry : combinedInputs.entrySet()) {
            checkInterrupted();
            internalInputs.add(new DemandEdge(entry.getKey(), entry.getValue()));
        }
        return new IndexedVariant(effectiveOutput, consumers, internalInputs);
    }

    private record IndexedVariant(BigInteger effectiveOutput, List<DemandEdge> consumers,
            List<DemandEdge> internalInputs) {
    }

    private record DemandEdge(int keyIndex, BigInteger amount) {
    }

    private static BigInteger ceilDivide(BigInteger value, BigInteger divisor) {
        BigInteger[] division = value.divideAndRemainder(divisor);
        return division[0].add(division[1].signum() == 0 ? ZERO : ONE);
    }

    private static boolean positive(BigInteger value) {
        return value != null && value.signum() > 0;
    }

    private static <K> BigInteger value(Map<K, BigInteger> values, K key) {
        return values.getOrDefault(key, ZERO);
    }

    private static <K, E1 extends Exception, E2 extends Exception> Map<K, BigInteger> copyNonNegative(
            Map<K, BigInteger> values, String label,
            AelisCyclicRegionDetector.Checkpoint<E1, E2> checkpoint) throws E1, E2 {
        if (values == null || values.isEmpty()) {
            return Map.of();
        }
        var copy = new LinkedHashMap<K, BigInteger>();
        for (var entry : values.entrySet()) {
            checkpoint.check();
            Objects.requireNonNull(entry.getKey(), label + " key");
            BigInteger value = Objects.requireNonNull(entry.getValue(), label + " value");
            if (value.signum() < 0) {
                throw new IllegalArgumentException(label + " must be non-negative");
            }
            if (value.signum() > 0) {
                copy.put(entry.getKey(), value);
            }
        }
        return Map.copyOf(copy);
    }

    private static <K, V, E1 extends Exception, E2 extends Exception>
            Map<K, List<Variant<K, V>>> copyVariants(Map<K, List<Variant<K, V>>> variants,
                    AelisCyclicRegionDetector.Checkpoint<E1, E2> checkpoint) throws E1, E2 {
        if (variants == null || variants.isEmpty()) {
            return Map.of();
        }
        var copy = new LinkedHashMap<K, List<Variant<K, V>>>();
        for (var entry : variants.entrySet()) {
            checkpoint.check();
            Objects.requireNonNull(entry.getKey(), "variant key");
            var list = new ArrayList<Variant<K, V>>();
            if (entry.getValue() != null) {
                for (Variant<K, V> variant : entry.getValue()) {
                    checkpoint.check();
                    if (!entry.getKey().equals(variant.output)) {
                        throw new IllegalArgumentException(
                                "Variant output does not match its key");
                    }
                    list.add(variant);
                }
            }
            copy.put(entry.getKey(), List.copyOf(list));
        }
        return Map.copyOf(copy);
    }

    private static <K, V> void mergePositive(
            Map<K, BigInteger> target, Map<K, BigInteger> addition) {
        for (var entry : addition.entrySet()) {
            if (entry.getValue().signum() > 0) {
                target.merge(entry.getKey(), entry.getValue(), BigInteger::add);
            }
        }
    }

    private static void requirePositive(BigInteger value, String label) {
        Objects.requireNonNull(value, label);
        if (value.signum() <= 0) {
            throw new IllegalArgumentException(label + " must be positive");
        }
    }

    private record ComponentPlan<K, V>(Map<V, BigInteger> firings,
            Map<K, BigInteger> missing,
            Map<K, BigInteger> requiredAvailable,
            Map<K, BigInteger> minimumSeeds,
            Map<K, BigInteger> externalDemands,
            Map<K, BigInteger> surplus,
            List<ScheduleStep<K, V>> executionSchedule) {
    }

    private record SeedSchedule<K, V>(Map<K, BigInteger> missing,
            Map<K, BigInteger> balance,
            Map<K, BigInteger> minimumBalance,
            List<ScheduleStep<K, V>> executionSchedule) {
    }

    private static final class TarjanState<K> {
        private final Map<K, Set<K>> adjacency;
        private final Map<K, Integer> indexes = new HashMap<>();
        private final Map<K, Integer> lows = new HashMap<>();
        private final ArrayDeque<K> stack = new ArrayDeque<>();
        private final Set<K> onStack = new HashSet<>();
        private final List<List<K>> components = new ArrayList<>();
        private int nextIndex;

        private TarjanState(Map<K, Set<K>> adjacency) {
            this.adjacency = adjacency;
        }

        private void visit(K key) throws InterruptedException {
            var traversal = new ArrayDeque<TarjanFrame<K>>();
            enter(key, null, traversal);
            while (!traversal.isEmpty()) {
                checkInterrupted();
                TarjanFrame<K> frame = traversal.peek();
                if (frame.neighbors.hasNext()) {
                    K target = frame.neighbors.next();
                    if (!indexes.containsKey(target)) {
                        enter(target, frame.key, traversal);
                    } else if (onStack.contains(target)) {
                        lows.put(
                                frame.key,
                                Math.min(lows.get(frame.key), indexes.get(target)));
                    }
                    continue;
                }

                traversal.pop();
                if (frame.parent != null) {
                    lows.put(
                            frame.parent,
                            Math.min(lows.get(frame.parent), lows.get(frame.key)));
                }
                if (!Objects.equals(lows.get(frame.key), indexes.get(frame.key))) {
                    continue;
                }
                var component = new ArrayList<K>();
                K member;
                do {
                    checkInterrupted();
                    member = stack.pop();
                    onStack.remove(member);
                    component.add(member);
                } while (!member.equals(frame.key));
                components.add(List.copyOf(component));
            }
        }

        private void enter(K key, K parent,
                ArrayDeque<TarjanFrame<K>> traversal) {
            int index = nextIndex++;
            indexes.put(key, index);
            lows.put(key, index);
            stack.push(key);
            onStack.add(key);
            traversal.push(new TarjanFrame<>(
                    key, parent,
                    adjacency.getOrDefault(key, Set.of()).iterator()));
        }
    }

    private record TarjanFrame<K>(K key, K parent, Iterator<K> neighbors) {
    }
}
