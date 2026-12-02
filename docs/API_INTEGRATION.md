# Applied Enhancements API Integration Guide

[中文文档](API_INTEGRATION_ZH.md)

[Exact CPU execution](#exact-cpu-execution) · [Shared batch execution](#shared-batch-execution)

Applied Enhancements `1.2.0` for Minecraft `1.21.1` builds against AE2 `19.2.18` and retains
the `[19.2.17,)` dependency range. Public API
signatures use AE2 types; internal CPU display hooks are isolated compatibility
implementation and require runtime verification after dependency changes.

This guide covers dependency declarations, public APIs, registration, and client and server integration for NeoForge mod authors.

## Startup mode and API calls

`crafting.aelis.enable_automatic_planner` in `config/appliedenhancements-common.toml`
is the startup master switch for **all** Applied Enhancements effects on AE2.
It defaults to `false`. Set the same value on client and server and restart
both; a config reload cannot install or remove class patches. Enabled peers
require the mod's payloads; off peers register none. Mixed modes cannot connect.
Off, neither AE2 classes nor their packet codecs are patched by this mod. Finish
or cancel active AELIS jobs **before** switching off: there is no migration that
converts a running CPU job or rewrites its saved state for native AE2.

The public Java classes remain present. Pure data types, read-only quantity and
metadata queries, and registration snapshots remain usable. An explicit call,
interface implementation, tag or registration cannot opt native AE2 back in:

| Call in off mode | Contract |
|---|---|
| `AelisCraftingPlanner.tryExecute` or legacy `MaxFastCraftingPlanner.tryExecute` | `applied()` is false and `shouldFallback()` is true (diagnostic: `integration_disabled`). No error, branch failure, callback or change to the supplied tree, inventory or missing counter. Continue the host's original planning path. |
| `AelisExactCraftingService.begin` (either overload) | Throws `IllegalStateException` **synchronously**, before producing a future or starting a job, even for zero or a long-sized amount. For a native request that fits, call AE2's `ICraftingService` yourself; no exact request is silently narrowed. |
| `AelisCycleExecutionApi.preparePlan`, `attachToPlan`, `attachExecutionMetadata`, `copyMetadata` | Return the supplied plan unchanged (`copyMetadata` returns the target). No wrapper, metadata attachment or native CPU capability is installed. Extraction helpers use the original inventory; native dispatch gets no cycle limits, progress accounting or provider callbacks from this mod. |
| Terminal, pattern and item actions | Registrations can still be recorded and listed, but terminal `supports` is false. These integrations do not call resolvers, menu providers or AE2's pattern decoder. Quick Move cannot be enabled and `paste` returns false. `PatternBatchMoveApi.requestMove` sends nothing; `execute` returns a failed `Result` (`Failure.INVALID_MENU`, zero moved). |

The rest of the guide describes **enabled mode** unless noted. See the
[configuration and impact inventory](../CONFIGURATION.md#what-the-master-switch-covers)
for the planning, CPU/save, storage, UI, networking and optional-mod hooks.

## Compatibility baseline

| Component | Version / validation baseline | Notes |
|---|---:|---|
| Minecraft | `1.21.1` | Declared game range: `[1.21.1]` |
| Java | `21` | Compilation and runtime target |
| NeoForge | `21.1.248` | Development runtime. Declared range: `[21.1.220,)` |
| Applied Energistics 2 | `19.2.18` | Declared range: `[19.2.17,)`; public signatures directly reference AE2 types |
| Applied Enhancements | `1.2.0` | Version covered by this guide |

BigInteger plans are submitted without a universal CPU capability precheck. A saturated long projection does not force `simulation()` or override the CPU's submission result. Server-side integrations should read exact quantities through `AelisExactCraftingPlanApi.read(plan)`; `AelisCycleExecutionApi.copyMetadata` preserves them. The legacy `isPreviewOnly` marker now only indicates a saturated projection. The standard long fields remain projections, so acceptance by an unadapted CPU does not establish exact BigInteger execution support.

`AelisExactCraftingPlanApi.getBytes(plan)` provides the whole plan's rounded-up storage estimate as a BigInteger, using native bytes when exact metadata is absent. State accumulation retains exact fractional byte costs, and `copyMetadata` preserves the resulting integer. It is synchronized for the confirmation title without adding a CPU capability gate.

Only the following packages are part of the stable integration surface:

```text
com.appliedenhancements.api
com.appliedenhancements.api.client
```

The following are implementation details and do not carry source or binary compatibility guarantees:

- `com.appliedenhancements.mixin`;
- `com.appliedenhancements.client`;
- `com.appliedenhancements.runtime`;
- `com.appliedenhancements.integration`;
- `com.github.appliedenhancements`;
- bridges, payloads, constants, and other classes outside the public API packages.

## Exact planning and metadata

With integration enabled, call `AelisExactCraftingService.begin` on the server thread, then wait asynchronously for the result. There is no 256-digit API limit. Non-positive amounts become empty orders. `REPORT_MISSING_ITEMS` and `CRAFT_LESS` are accepted; reduced native attempts use their own exact request context.

```java
var request = AelisCraftingRequest.of(outputKey, new BigInteger("10000000000000000000"));
Future<ICraftingPlan> pending = AelisExactCraftingService.begin(level, requester, request);
// After completion; never block the server thread waiting for the future:
AelisPlanMetadata metadata = AelisExactCraftingPlanApi.read(plan);
AelisExecutionRequirement requirement = metadata.executionRequirement();
```

The immutable snapshot exposes final output, bytes, crafted/missing/stored/infinite quantities, complete pattern counts, planner path and `projectionSaturated`. Ordinary plans promote long values to BigInteger; already lost precision cannot be recovered. Exact task counts replace the projected task ledger, while exact material maps override corresponding projected entries.

`requiresExactExecution()` reports overflowing output, pattern counts, supplied/infinite inputs, aggregate crafted quantities or a saturated projection. Byte or missing-quantity overflow alone requires exact metadata, exposed by `requiresExactMetadata()`. These queries do not accept or reject a CPU submission. The older `requiresExactExecution(plan)` retains its narrower contract; new consumers should use the structured query.

When `Result.shouldFallback()` is true, `fallbackCategory()` supplies a stable `AelisFallbackReason` instead of requiring string parsing. Unknown details map to `OTHER`, errors to `INTERNAL_ERROR`, and success or branch failure to `NONE`. Both the AELIS and legacy MaxFast results expose this query; diagnostic text remains available.

`crafting.aelis.enable_big_integer_planning` is a narrower preference: with the master on, disabling it changes automatic AELIS arithmetic, not the precision of an explicit exact service request. It cannot enable exact service calls when the master is off.

## Development dependency

Applied Enhancements does not yet publish a separate Maven API artifact. Place the release JAR in your project's `libs` directory and reference it with `compileOnly`:

```groovy
dependencies {
    // Integrations normally depend on AE2 directly because its types appear
    // in the public Applied Enhancements signatures.
    compileOnly "org.appliedenergistics:appliedenergistics2:19.2.18"

    // Compile against the API without embedding this mod in your own JAR.
    compileOnly files("libs/appliedenhancements-1.2.0.jar")

    // Add this only when the development run needs the integration at runtime.
    runtimeOnly files("libs/appliedenhancements-1.2.0.jar")
}
```

If your integration unconditionally loads Applied Enhancements API classes, declare a required dependency in `neoforge.mods.toml`:

```toml
[[dependencies.yourmod]]
modId="appliedenhancements"
type="required"
versionRange="[1.1.9,)"
ordering="AFTER"
side="BOTH"
```

If all API references are isolated behind an optional compatibility layer, declare an optional dependency instead:

```toml
[[dependencies.yourmod]]
modId="appliedenhancements"
type="optional"
versionRange="[1.1.9,)"
ordering="AFTER"
side="BOTH"
```

Optional integrations must isolate every API reference in classes that are loaded only when Applied Enhancements is present:

```java
if (ModList.get().isLoaded("appliedenhancements")) {
    AppliedEnhancementsCompat.register();
}
```

A runtime Mod ID check is not sufficient when a main mod class, field, method signature, or static initializer directly references this API. Such references can still cause `NoClassDefFoundError` before the check executes.

## API overview

The main integration types are listed below; exact request and metadata types are described above. Side labels describe where an integration should call them; the shared `api` package also contains APIs whose operations belong exclusively to the client.

| API | Side | Recommended lifecycle | Purpose |
|---|---|---|---|
| `AelisCraftingPlanner` | Server | Once per AE2 crafting calculation | Invokes AELIS explicitly |
| `MaxFastCraftingPlanner` (deprecated) | Server | Existing `1.0.3` integrations only | Retains the old planner interface, callbacks and result signatures while delegating to AELIS |
| `AelisCycleExecutionApi` | Server | CPU submission and execution | Attaches, copies, and reads cycle metadata; detects compatible CPUs |
| `AelisCycleExecutionPlan` | Server | Lifetime of one crafting plan | Describes proven cycle steps, seed floors, and protected keys |
| `AelisCycleSeedPolicy` | Server | Set when constructing a cycle plan | Selects minimum-seed preservation or maximum-throughput behavior |
| `AelisCycleRuntimeController` | Server | Lifetime of one running CPU job | Enforces cycle order and final-output retention |
| `AelisCycleAwareCpu` | Server | Implemented by a custom CPU | Declares support for AELIS cycle execution |
| `InfiniteStorageCellMarker` | Both | Implemented by a runtime storage type | Marks a runtime infinite-storage implementation |
| `InfiniteStorageCells` | Both | Data pack or runtime query | Exposes the public infinite-cell item tag |
| `PatternDuplicateApi` | Both | Register during Common Setup | Resolves outputs and finds duplicate or invalid patterns |
| `PatternOutputResolver` | Both | Register during Common Setup | Decodes outputs from third-party encoded patterns |
| `PatternTerminalIntegrationApi` | Client | Register during Client Setup | Adds support to a compatible pattern-terminal screen |
| `PatternBatchMoveApi` | Client and server | Register server handlers during Common Setup | Performs atomic pattern batch movement |
| `PatternQuickMoveSession` | Client only | Create once per open screen | Manages selection, cut buffers, and overlays |
| `NetworkItemContextMenuApi` | Client only | Register during Client Setup | Extends the ME network-item context menu |
| `PatternSlotRef` | Both | Current terminal session only | Identifies a machine container and pattern slot |
| `MolecularBalancedBatchProvider` | Server | Implemented by the provider type | Receives paired CPU scheduling-batch callbacks |

## Sides, registration and synchronization

| Integration | Registration and execution | Synchronization contract |
|---|---|---|
| Planner and cycle CPU | Calculate on the logical-server calculation's owning thread; mutate a running controller on its CPU's server thread | Results, callbacks, plans and snapshots are Java objects, not automatic network messages. A custom CPU owns its persistence and client status synchronization |
| Pattern output resolver | Register once during Common Setup on both physical client and dedicated server; use the caller's `Level` | Registries are local to each process. Matching registrations keep client filtering and server-side invalid-pattern checks consistent |
| Pattern-terminal and context-menu registrations | Register once during Client Setup; isolate screen classes from dedicated-server class loading | Registrations and actions stay on the client. Server changes use validated helpers or the integration's own validated payload |
| Batch movement | Register server handlers during Common Setup; call `requestMove` on the client or `execute` on the server | There is no public result callback or future. Observe authoritative menu updates, or provide your own result protocol |
| Infinite-cell item tag | Load server data-pack tags and query after tags are available | Minecraft synchronizes item tags. The Java marker interface is a local type capability, not a synchronization mechanism |

Use the same Applied Enhancements build and startup mode on both sides. **Enabled mode requires payload protocol `12`.** It synchronizes feature settings, calculation progress, planner labels, exact material and storage totals, and an on-demand crafting graph of up to 512 material nodes, 2048 edges and 512 KiB. Exact pattern counts, registrations and CPU execution state stay on the server. **Off mode registers no mod channels and leaves AE2's own `CraftingStatus` encoding and traffic unchanged.**

Registration APIs expose immutable snapshots but no unregister or replace operation. Do not register again on world load, screen opening, or every connection. Planner callbacks run in the calculation's context, possibly on worker threads; schedule UI or world work onto its owning thread.

### Migrating from the 1.0.3 planner API

`MaxFastCraftingPlanner` remains as a deprecated compatibility facade for integrations compiled against `1.0.3`, including its `PauseCheckpoint`, `ProgressListener`, `Result`, `createConfigured(...)`, `create(...)` and `tryExecute(...)` signatures. It delegates planning to AELIS and does not restore the old implementation or rename the current UI/configuration back to MAX_FAST.

Its factory signatures remain `createConfigured(PauseCheckpoint, ProgressListener)` and `create(int, int, PauseCheckpoint, ProgressListener)`. `NO_PAUSE`, `ProgressListener.NONE`, all five progress callbacks and the eleven `Result` components retain their `1.0.3` types. This facade has no `ICraftingService` factory overload and is not scheduled for removal by its current deprecation annotation.

Use `AelisCraftingPlanner` for new development. When migrating source, update the planner type and its nested callback/result types together; they are distinct Java API types. Use the AELIS overload accepting `ICraftingService` when exact cycle candidates need recovery, and follow the cycle-plan submission and CPU protocol below. Legacy class linkage does not imply that an independent CPU has opted into the newer phase protocol.

## 1. AELIS planner

### Core rules

- Explicit and automatic AELIS planning both require the startup master. A loaded mod or a constructed planner is not evidence that AE2's integration is enabled; handle `shouldFallback()`.
- Create one `AelisCraftingPlanner` instance for each AE2 crafting calculation.
- The same instance may be reused for the real and simulated attempts of that calculation.
- Planner instances are not thread-safe and must not be shared across calculation roots or parallel threads.
- The API operates on AE2 crafting-tree internals, so Applied Enhancements must be loaded and its corresponding Mixins must be active.

### Creating a planner

Use the server-configured node and compilation budgets:

```java
AelisCraftingPlanner planner = AelisCraftingPlanner.createConfigured(
        AelisCraftingPlanner.NO_PAUSE,
        AelisCraftingPlanner.ProgressListener.NONE);
```

Use integration-defined budgets and progress callbacks:

```java
AelisCraftingPlanner planner = AelisCraftingPlanner.create(
        100_000,
        2_000,
        () -> {
            // Optional cooperative pause point. Throw InterruptedException
            // when the calculation has been cancelled.
        },
        new AelisCraftingPlanner.ProgressListener() {
            @Override
            public void compilationStarted() {
            }

            @Override
            public void nodeDiscovered() {
            }

            @Override
            public void executionStarted(long totalUnits) {
            }

            @Override
            public void executionStep() {
            }
        });
```

Use positive `maxNodes` and `compileBudgetMillis` budgets. The factories normalize non-positive values to `1`.

The complete factory set is `createConfigured(PauseCheckpoint, ProgressListener)`, its overload with a final `ICraftingService`, `create(int, int, PauseCheckpoint, ProgressListener)`, and its overload with a final `ICraftingService`. Null pause/listener arguments use no-op implementations; a null service disables recovery from the raw service index, while ordinary tree planning remains available. `ProgressListener` also exposes `compilationStep()`.

### Execution and fallback

```java
AelisCraftingPlanner.Result result = planner.tryExecute(
        root,
        inventory,
        requestedAmount,
        simulation,
        missingItems);

if (result.branchFailure() != null) {
    // This is a terminal AE2 branch failure and should normally propagate.
    throw result.branchFailure();
}

if (result.applied()) {
    // AELIS applied this request to the supplied simulation inventory and
    // missing-item counter.
    return;
}

if (result.shouldFallback()) {
    // The API restored missingItems and AE2 candidate state. It is now safe to
    // continue with another planner or AE2's native request path.
    runNativePlanner();
}
```

`fallbackReason`, `error`, node statistics, and timing fields are diagnostic information. Do not treat a specific fallback-reason string as a stable protocol. A non-null `branchFailure` is not a normal compatibility fallback.

Recoverable `RuntimeException` and `LinkageError` failures return a fallback result
with `error()` and `fallbackCategory() == INTERNAL_ERROR`; they do not terminate
the calculation. The wrapper restores `missingItems` and built candidate states
before returning. Missing integration/context also returns a fallback result.
`InterruptedException` and other `Error` subclasses restore attempt state and
propagate so cancellation and fatal failures retain their meaning. A non-null
`branchFailure()` remains an AE2 branch failure.

Progress callbacks run in the calculation context and must not mutate live world
or UI state off its owning thread. A recoverable callback failure follows the
same fallback contract. Use the stable category for handling and the original
reason/error for diagnostics; do not parse a message as an API protocol.

### Secondary outputs and optional rewrites

Item/fluid byproducts are valid outputs and retain separate material quantities.
If a candidate optimization or external wrapper cannot be represented, retain
the complete original tasks and continue with the native/compatible path. Do not
construct a reduced single-output plan just to avoid an optional integration.
This recovery does not create missing seeds/materials or waive dispatch ownership.

Always retain the return value of `attachToPlan`, `copyMetadata` and `preparePlan`.
Read the complete exact task map through the public metadata API rather than
merging it with the long projection. Replanning is required when recipe semantics
or cyclic work changes. Unreadable scaled rewrites restore the original exact
work; native smart-doubling preserves wrapper identity and exact remainders.

### Native smart doubling

`AelisSmartDoublingApi` provides read-only classifications, available since `1.1.1`
at both compile time and runtime:

| Query | Result |
|---|---|
| `isExternallyManaged(IPatternDetails pattern)` | True when EAEP's per-pattern `eap$allowScaling()` switch is enabled or the pattern is an existing supported EAEP/Useless scaled wrapper; null returns false |
| `isExternallyManagedProvider(ICraftingProvider provider)` | True for the optional Useless smart-provider marker; null returns false |

Query current pattern state on its owning scheduling thread. A true result means
preserve the external wrapper's identity and task counts, bypassing only a second
local multiplier; false permits ordinary local batching. Installing an addon alone
does not enable bypass. Neither query checks capacity, material ownership or
execution capability.

```java
if (AelisSmartDoublingApi.isExternallyManaged(pattern)) {
    dispatchUnchanged(pattern, inputs);
} else {
    dispatchWithLocalBatching(pattern, inputs);
}
```

A recognized optional enabled-state query that throws `RuntimeException` or
`LinkageError` conservatively retains external management to prevent double scaling.
This does not prove that the wrapper is readable or dispatch will succeed; retain
original exact tasks when the wrapper cannot be fully reconciled.

Optional wrapper adapters read `getOriginal()` and the native multiplier without
requiring or adding the internal `AelisScaledPattern` interface. Exact task metadata
preserves native splits when their weighted sum matches source work. A mismatched
finite projection is repaired with an exact remainder; unreadable or unrecognized
rewrites restore the original exact tasks. Saturated long previews retain a
BigInteger ledger, so bypassing another scale never truncates requested output.
Unknown wrappers are not inferred from class names or an installed provider mod.

Reflection discovery is cached per class, while enabled state is read for each
decision. The API performs no network/storage scans or per-tick whole-network scans.
New addon contracts require an adapter or the established native ABI; keep client
and server builds aligned.

### Planner provenance and cycle metadata for direct API calls

With the master on, a successful explicit request preserves the `AELIS` source label for ordinary and cyclic plans. A disabled-mode fallback does not label or modify a native plan.

For terminal orders above `Long.MAX_VALUE`, pass the AE2 calculation root and the current attempt's `long` amount to `tryExecute`. The call matching the original request uses the terminal's full `BigInteger` quantity. A successful plan carries the exact output, material quantities, and byte estimate. Native fallback and reduced AE2 attempts use the amount supplied by the host for that attempt.

When the requested output is also a cycle's startup seed, the solver may borrow only the proven missing startup amount from stock hidden by AE2's output-ignore operation. The borrowed amount is recorded as real plan input and must be returned in addition to the requested new output under both `PRESERVE_MINIMUM` and `MAX_THROUGHPUT`. Ordinary recipes still ignore existing output stock. Rejected branches and unsuccessful attempts restore borrowed inventory and extraction accounting; missing real seeds or other materials still prevent submission.

In enabled mode, direct API calls can produce cyclic plans, preserve seeds and submit to supported CPUs. Use the overload accepting `ICraftingService` when recursion-hidden candidates must be recovered:

```java
var planner = AelisCraftingPlanner.createConfigured(
        AelisCraftingPlanner.NO_PAUSE,
        AelisCraftingPlanner.ProgressListener.NONE,
        grid.getCraftingService());
```

After `tryExecute(...)` returns `applied() == true`, the native `CraftingSimulationState.buildCraftingPlan(...)` method already includes the AELIS source label and any cycle metadata. Attach them explicitly when constructing a custom plan, including an ordinary plan:

```java
ICraftingPlan plan = buildCustomPlan();
plan = AelisCycleExecutionApi.attachToPlan(inventory, plan);
```

`attachToPlan` requires a non-null simulation state. If either simulation-state
integration bridge is unavailable, it returns the original plan unchanged;
that return does not establish that cycle/exact metadata was attached. Only
attach after a successful attempt, and inspect the returned plan through
`getPlan` and `AelisExactCraftingPlanApi.read` before selecting an execution path.

Copy metadata when replacing a plan without changing its cyclic patterns or firing counts:

```java
ICraftingPlan replacement = buildReplacementPlan(plan);
replacement = AelisCycleExecutionApi.copyMetadata(plan, replacement);
```

Always use the returned plan: custom implementations may be wrapped in enabled mode. These methods preserve the source cycle schedule, seed policy, exact material/task/output metadata and planner path. The target retains its native accounting fields; exact metadata and normalized task projections remain authoritative for extended execution. Quantity wrappers around cyclic patterns are unwrapped and their factors are restored to firing counts; ordinary wrappers are retained. Replan if cyclic structure or counts change. These calls do not acquire manual inventory reservations or override the master switch.

## 2. Cycle-aware CPU execution

Submit the tagged plan through AE2's crafting service to use managed execution; the physical CPU does not need a second dispatch API. A custom CPU that **bypasses** that service and executes the recipes itself must implement `AelisCycleAwareCpu` and use the runtime metadata:

```java
var cyclePlan = AelisCycleExecutionApi.getPlan(plan).orElse(null);
if (cyclePlan != null) {
    var runtime = AelisCycleRuntimeController.withCyclePhase(cyclePlan);
}
```

`AelisCycleExecutionPlan.seedPolicy()` selects cross-order behavior. `PRESERVE_MINIMUM` keeps `minimumSeeds()` active after the compressed schedule; `MAX_THROUGHPUT` does not reserve a post-order seed floor. Phase-aware execution still waits for tracked cycle outputs under either policy.

On the native AE2 CPU, a cycle scheduling pass exposes one eligible pattern and a craft quota, not the full job. Batch executors may keep their own acceleration if they honor that task count, take the advertised inputs from the CPU inventory supplied for this pass, post native waiting outputs, and debit the task only on acceptance. Do not cache a task or inventory across passes. The CPU accounts for the actual debit without counting provider API commits twice. When substitute costs cannot prove a safe bulk limit, only one guarded recipe's inputs are made available. Ordinary jobs are unchanged. Executors using a private task or return ledger still need explicit integration.

While a runtime has active seed protection:

- only `currentStep()` is an eligible cycle pattern;
- call `canDispatch(patternDefinition, possibleInputKeys)` before ordinary or cycle dispatch;
- call `patternDispatched(patternDefinition, crafts)` only for the active cycle step, using its actual accepted craft count, never for ordinary prerequisites or work after the cycle schedule;
- call `recordReturned(key, settledAmount)` after settling returned output, never for simulated insertion; AE2-style CPUs should use the actual decrease in waiting output, since standalone final output returns to ME even when its link accepts zero;
- use `requiredRetainedAmount(key)` or `maximumConsumableAmount(key, currentlyStored)` to prevent ordinary work from crossing the current seed floor;
- use `amountToRetain(key, incoming, currentlyStored)` before routing final output to the requester;
- persist `snapshot()` together with the execution plan and restore through `withCyclePhase(plan, state)`.

Complete plans retrieved through `getPlan`, `attachToPlan`, or `copyMetadata` receive `phase()` metadata containing ordinary prerequisites and actual cycle outputs. After explicitly opting in through `withCyclePhase`, `canDispatch` blocks unrelated ordinary work during this phase while allowing necessary prerequisites. `isComplete()` still means cyclic steps have been dispatched; `isCyclePhaseComplete()` additionally requires tracked outputs to return. Defer job cleanup until this phase completes even if the requested output has already been delivered, so final seed-restoration steps can finish. Custom persistence must retain `phase()` and the state's `exactPendingOutputs()` and `exactRemainingCrafts()` to avoid saturation loss, and restore through `withCyclePhase(plan, state)`.

The existing `new AelisCycleRuntimeController(plan)` and `(plan, state)` constructors retain legacy concurrent dispatch without a return barrier, so existing third-party CPUs that do not call `recordReturned` will not stall after upgrading. CPU integrations opting into `withCyclePhase` must also settle output returns and defer completion cleanup. Existing plan and state constructors remain available.

`getPlan(ICraftingPlan)` returns an `Optional<AelisCycleExecutionPlan>` and prepares missing phase metadata when the available graph is sufficient. Use its returned value rather than assuming the source carrier was mutated. If required patterns cannot be recovered, `phase()` can remain null and legacy scheduling is retained; the controller factory cannot reconstruct missing patterns by itself.

| Public cycle type | Data and validation |
|---|---|
| `AelisCycleExecutionPlan` | Canonical arguments: `List<Step> steps`, `Map<AEKey, Long> minimumSeeds`, `Set<AEKey> protectedKeys`, `AelisCycleSeedPolicy seedPolicy`, nullable `Phase phase`. Steps must be nonempty; amount entries must be positive. Collections are copied |
| `Step` | `AEKey patternDefinition`, positive `long crafts`, `Map<AEKey, Long> inputsPerCraft`, `Set<AEKey> selfReplenishingInputs`, positive `BigInteger exactCrafts`. `crafts` is `min(exactCrafts, Long.MAX_VALUE)`. The original four-argument long constructor and the four-argument BigInteger overload coexist. Every input belongs to `protectedKeys`; self-replenishing keys belong to the step's inputs |
| `Phase` | `Set<AEKey> prerequisitePatterns`, `Map<AEKey, Map<AEKey, Long>> outputsPerPattern`. Output amounts are per firing, not totals for the order. A non-null phase must contain an output-map entry for every scheduled pattern definition |
| `AelisCycleRuntimeController.State` | `int stepIndex`, `long remainingCrafts`, `Map<AEKey, Long> pendingOutputs`, `BigInteger exactRemainingCrafts`, `Map<AEKey, BigInteger> exactPendingOutputs`. The long count and map values are saturated compatibility projections of the exact fields and must match them. `State(int, long)` creates empty pending maps; completed state uses `stepIndex == steps.size()` and `exactRemainingCrafts().signum() == 0` |
| `AelisCycleAwareCpu` | Default `supportsAelisCycleExecution()` returns true. `AelisCycleExecutionApi.supports(ICraftingCPU)` checks the capability; it does not install hooks |

The three-argument plan constructor retains `MAX_THROUGHPUT`; the four-argument constructor accepts a policy and starts without phase metadata. `State` retains `State(int, long)` and `State(int, long, Map<AEKey, Long>)`; exact restoration uses `State(int, BigInteger, Map<AEKey, BigInteger>)`. `patternDefinitions()` lists cyclic definitions. `runtime.plan()`, `isCyclePattern(AEKey)`, `currentStep()`, `remainingCrafts()` and `exactRemainingCrafts()` support dispatch inspection. `canDispatch` does not itself extract or validate inventory.

`withCyclePhase(plan, state)` validates `state.exactPendingOutputs()` against already dispatched work: completed steps contribute their full `step.exactCrafts()`, the current step contributes only `step.exactCrafts().subtract(state.exactRemainingCrafts())`, and future steps contribute nothing. Every pending key must be explainable by those outputs, with a positive amount no greater than their total exact production. A null `phase()` requires an empty pending map. The legacy constructors deliberately discard phase metadata and pending-output entries rather than restoring the new protocol; never use them to load a phase-aware saved job.

Make returned products available for subsequent cyclic dispatch, using `amountToRetain` to retain final-output material needed by remaining cycles. Batch size is the minimum supported by all current inputs, `remainingCrafts()`, and the provider's safe limit. Use `remainingCrafts()` as a bounded long dispatch window; total remaining work and pending-output accounting use BigInteger. Per-dispatch material quantities and the existing long retention helpers retain their long limits. Advance by the actual dispatched count; do not fix batches to initial seed stock or add unplanned work.

On a native AE2 CPU, AELIS bounds the task at the tick's dispatch call, including batchers that do not call `executeCrafting`. AELIS advances by the accepted crafts debited from that task before settling the batch's returns.

Planning derives the startup seed vector from the cycle dispatch schedule and counts stock consumed by downstream recipes in the job's ME inputs. Under `PRESERVE_MINIMUM`, the plan covers the requested output and retains the minimum startup vector. Keep the reserve in the CPU inventory until normal job cleanup returns it to ME storage, and deliver the full requested quantity.

When AE2 prunes a recursive branch, the planner also recovers the ordinary recipes supplying consumables to that branch. It uses available stock first and schedules the upstream work for the balance. A missing startup seed or an unavailable raw ingredient still appears as a shortage.

When a provider can return products during `pushPattern`, register the expected items in the CPU's waiting inventory before calling the provider. Keep those entries for delayed returns. If the provider refuses the push, roll back only that push's outstanding quantities so returns from earlier accepted work stay settled.

Do not implement only the marker interface. A CPU that advertises the capability but ignores ordering, protected inputs, final-output retention, or persistence can still deadlock.

The built-in native and quantum CPU integrations support no-output completion for marked Data Energistics order packages with both automatic planning and direct API submission. Quantum CPUs record only the actual package output registered after successful dispatch; native CPUs align DE's existing completion records with batch counts. Settling a virtual package still requires the cycle phase to finish before job cleanup. Manual cancellation remains immediate. Independent CPUs implementing virtual outputs must preserve DE's semantics instead of materializing packages or treating requester acceptance as the completion record.

### Public CPU integration helpers

External CPU integrations can perform normalization, guarded input access and persistence through `AelisCycleExecutionApi` without importing implementation classes from `runtime`:

| Method | Contract |
|---|---|
| `ICraftingPlan preparePlan(ICraftingPlan plan)` | Returns the plan to submit, with cyclic quantity wrappers normalized and metadata retained/prepared. Always use the returned plan |
| `Map<AEKey, Long> getCyclicCraftAmounts(ICraftingPlan plan)` | Immutable cyclic-material amounts; empty when absent. This is not the runtime pending-output map |
| `ICraftingInventory guardInputs(AelisCycleRuntimeController runtime, AEKey patternDefinition, ICraftingInventory inventory)` | Nullable runtime is allowed and returns the original inventory. A null result means dispatch is forbidden. Use the returned inventory for the entire extraction, including additional batch inputs and rollback |
| `long dispatchedCrafts(AelisCycleRuntimeController runtime, AEKey patternDefinition, KeyCounter[] inputs)` | Actual firing count represented by aggregated inputs for the active cycle step; returns zero for non-current work. Inputs and holders must be non-null and each protected input must imply the same complete positive count within the remaining step |
| `CompoundTag writeRuntime(AelisCycleRuntimeController runtime, HolderLookup.Provider registries)` | Serializes the plan, phase and pending-output state of a non-null runtime |
| `Optional<AelisCycleRuntimeController> readRuntime(CompoundTag tag, HolderLookup.Provider registries)` | Restores supported runtime formats, including legacy v1. Empty indicates missing, invalid or unsupported state; do not silently resume a job that had saved cycle metadata as an ordinary order |

Call `preparePlan` before constructing the CPU's task map; reading `getPlan` alone does not replace that map. A guarded inventory belongs to one extraction attempt and cannot be cached across pattern changes or runtime advancement. `dispatchedCrafts` does not advance the controller. A step with no protected inputs is valid, but this helper cannot infer its actual firing count; the host must provide a verified count bounded by `remainingCrafts()` before calling `patternDispatched`.

```java
plan = AelisCycleExecutionApi.preparePlan(plan);
var runtime = AelisCycleExecutionApi.getPlan(plan)
        .map(AelisCycleRuntimeController::withCyclePhase)
        .orElse(null);

// Save only when this CPU still owns the corresponding job.
if (runtime != null) {
    jobTag.put("cycleRuntime",
            AelisCycleExecutionApi.writeRuntime(runtime, registries));
}

// On load, an existing but invalid tag is an error requiring safe job handling.
if (jobTag.contains("cycleRuntime")) {
    var restored = AelisCycleExecutionApi.readRuntime(
            jobTag.getCompound("cycleRuntime"), registries);
    if (restored.isEmpty()) {
        rejectOrCancelSavedJobSafely(); // Host-specific handling; preserve inventories.
        return;
    }
    runtime = restored.get();
}
```

For each insertion, retain the job's waiting-inventory reference before calling host code, because that code may finish the job. After a real insertion, report `max(0, min(offeredAmount, waitingBefore - waitingAfter))` to `recordReturned`; never report simulation results or count the same returned output twice. These helpers do not install CPU callbacks, submit jobs, or implement third-party virtual-output completion automatically.

### Shared batch execution

Use `AelisCpuBatchExecutor.tryDispatch(...)` to dispatch two or more independent copies of a fixed-input pattern. Pass the job's runtime, CPU stock and live waiting ledger, plus a limit bounded by the task count, CPU budget and provider capacity. The executor reserves only inputs already in stock, checks power and room for all outputs and containers, and registers expected returns before handing the aggregate input slots and craft count to the provider. The delivery callback calls `own.run()` at durable acceptance; the accounting callback debits the same count even if provider cleanup fails after acceptance. A zero result leaves the task uncommitted and permits the existing guarded single-copy path. The CPU still owns return callbacks, final-output retention, persistence, and virtual-output completion.

Standard `ICraftingService.submitJob` uses the plan's AELIS origin, including successful direct planner API results. Native CPU logic dispatches against its own ledger. For other schedulers a request for one unique emitted key reserves the selected CPU and the original byte capacity; a managed worker owns the real ingredients, tasks, requester link and waiting outputs. The reservation has no recipe inputs or patterns. A host must support normal requester jobs and advertise its active job. Unavailable capacity is a submission failure, not permission to run without a CPU. Orders requiring exact execution beyond the native long ledger stay with the exact executor.

With a NeoECOAE parallel provider, one accepted push can perform multiple fixed-input crafts, even on a CPU with one operation available. The worker cannot cross a protected step or spend in-flight products. Without a safe batch it uses guarded single dispatch. Plans produced by a different planner are unchanged.

For providers with a different material contract, the lower-level transaction is available:

Use `AelisBatchExecutionContext.acquire(runtime, patternDefinition, source)` on independent CPUs. Native scheduling hooks use `acquire(patternDefinition, source)` to pick up the active runtime. Pass the job's controller for cycle protection or use a null runtime for ordinary inventory access.

1. Skip the dispatch if `inventory()` is null. Use `maximumCrafts()` as a scheduling bound and check actual stock, capacity and permissions. Use the same inventory view for the first extraction, additional inputs and refunds. Acquiring it again can reset the available cycle budget. `hasCycleProtection()` identifies inventory that must pass through cycle guards, including infinite inputs.
2. Open `beginDispatch(actualInputs, actualCrafts)` before transferring materials. It checks the count, phase and protected inputs. Zero-input patterns may pass an empty array with a verified positive craft count. `beginProviderDispatch` shares an enclosing transaction when the runtime, pattern and input array match. Pass the same input holders.
3. Call `accepted()` immediately after the provider takes durable ownership. API providers can call `acceptCurrentDispatch()` at that point. Close the dispatch in all cases. Closing an unaccepted dispatch restores the cycle ledger, and the CPU refunds finite inputs it still owns through the original view. Closing a nested handle leaves rollback to its owner. Preserve acceptance if the provider reports an error after taking ownership.

Keep extraction, acceptance, returned-output callbacks and closing on the scheduling thread. The context is valid for one attempt. Record each actual returned output, including byproducts, once.

### Exact CPU execution

Read the full task ledger from `AelisExactCraftingPlanApi.getPatternTimes(plan)` and replace the plan's projected task counts with it. Call `getExactCyclicCraftAmounts(plan)` on `AelisCycleExecutionApi` to read cyclic production separately from total crafted output. These maps and the quantities returned by `read(plan)` are immutable.

- Store remaining tasks and final deliveries as `BigInteger`. Dispatch bounded `long` windows with room for owned stock and in-flight output, and deduct only accepted batches. Keep every item and fluid byproduct in the real output ledger.
- Use `AelisExactOutputProgress.delivered(actualAmount)` for real final-output settlement. Persist `remaining()` as a decimal string and restore it as a `BigInteger`. Persist durable pattern definitions and resolve them when reading the job. If restoration fails, reject or cancel the job while preserving materials. Infinite inputs represent virtual supply and produce no physical refunds.
- Expose remaining final output through `AelisExactCraftingCpu.aelis$getRemainingOutput()`. For CPU status, `aelis$getPendingOutputs()` sums each pattern's unissued count times its output amounts. Use the active-output ledger for work already dispatched and awaiting return. The pending-output map is optional for the host display.

An external planner can call `AelisExactCraftingPlanApi.attachExecutionMetadata(plan, output, tasks, infiniteInputs)`. Use the returned plan. A non-positive or null output, a null map or invalid entries leave the original metadata intact. Exact task counts replace the ledger in full, including when wrapping or scaling patterns. Use [native smart doubling](#native-smart-doubling) to avoid applying a second multiplier. Use `AelisCycleExecutionApi.copyMetadata(source, target)` when replacing a plan with equivalent work.

## 3. Infinite storage markers

### Item tag

Item-backed storage cells should prefer the public tag:

```text
#appliedenhancements:infinite_storage_cells
```

Create this resource in the integrating mod:

```text
src/main/resources/data/appliedenhancements/tags/item/infinite_storage_cells.json
```

Example:

```json
{
  "replace": false,
  "values": [
    "examplemod:infinite_item_cell",
    "examplemod:infinite_fluid_cell"
  ]
}
```

Java integrations can reuse the tag key or query a stack:

```java
TagKey<Item> tag = InfiniteStorageCells.ITEM_TAG;
boolean marked = InfiniteStorageCells.isMarked(stack);
```

`isMarked` returns false for a null or empty stack. The runtime marker has no methods and must be implemented by the storage inventory itself; implementing it only on the cell item does not mark the mounted inventory.

KubeJS can also add items to the tag:

```javascript
ServerEvents.tags('item', event => {
  event.add('appliedenhancements:infinite_storage_cells', [
    'examplemod:infinite_item_cell'
  ])
})
```

### Runtime marker

Special AE2 `StorageCell` implementations that cannot be associated reliably with an item can also implement the marker interface:

```java
public final class ExampleInfiniteInventory
        implements StorageCell, InfiniteStorageCellMarker {
    // StorageCell implementation omitted.
}
```

With both the master and `storage.infinite.enable_listing_limit_bypass` enabled, the marker opts the cell into unlimited extraction and infinite planning supply for keys it permits extracting. A simulation probe through the mounted wrapper preserves key and source checks; actual extraction does not deplete the marked backing cell. Listings retain the compact `9.2E` sentinel. Turning off just the bypass preserves the cell's original supply rules; unmarked finite cells are never inferred to be infinite from their amounts.

## 4. Third-party encoded patterns and pattern filters

### Registering an output resolver

Register once from Common Setup through `enqueueWork`:

```java
event.enqueueWork(() -> PatternDuplicateApi.registerOutputResolver(
        ResourceLocation.fromNamespaceAndPath("examplemod", "custom_patterns"),
        100,
        (patternStack, level) -> {
            if (!isExamplePattern(patternStack)) {
                return List.of();
            }
            return List.of(resolvePrimaryOutput(patternStack, level));
        }));
```

Resolver behavior:

- Higher priorities execute first. Equal priorities are ordered by registration ID.
- A `ResourceLocation` can be registered only once.
- Return an empty list when the resolver does not handle the item; the API then tries the next resolver.
- The first returned `AEKey` is the primary output used for duplicate grouping.
- Output quantities are deliberately absent, so duplicate comparison ignores produced amount.
- Resolver exceptions are logged and skipped before the API continues with another resolver or AE2's native decoder.

### Using duplicate and invalid-pattern detection directly

```java
List<PatternDuplicateApi.PatternEntry> entries = collectEntries();

Map<PatternSlotRef, AEKey> outputs =
        PatternDuplicateApi.indexPrimaryOutputs(entries, level);

Set<PatternSlotRef> duplicateSlots =
        PatternDuplicateApi.findDuplicateSlots(outputs);

Set<PatternSlotRef> invalidSlots =
        PatternDuplicateApi.findInvalidSlots(entries, level);
```

Integrations with their own stable grouping key can use the generic overload:

```java
Set<PatternSlotRef> duplicates =
        PatternDuplicateApi.findDuplicateSlots(customSlotToKeyMap);
```

`PatternSlotRef.containerId()` is the server ID AE2 assigns to the machine container, not a menu slot index. A reference is valid only while the current terminal remains open.

Its constructor is `PatternSlotRef(long containerId, int slot)`; `slot` must be non-negative. Constructing the record does not establish that the container or slot exists or that the player can access it.

`PatternDuplicateApi.isInvalidPattern(...)` reports encoded patterns that neither AE2 nor a registered custom output resolver can resolve. `outputMatchesSearch(...)` checks the localized display names of all resolved output keys against a lowercase filter.

The direct query methods are `resolveOutputs(ItemStack, Level)`, `primaryOutput(ItemStack, Level)`, `isInvalidPattern(ItemStack, Level)`, and `outputMatchesSearch(ItemStack, Level, String)`. `registeredOutputResolvers()` returns a registration snapshot. `findDuplicateSlots` accepts either `(Collection<PatternEntry>, Level)` or `Map<PatternSlotRef, K>`; `findInvalidSlots` and `indexPrimaryOutputs` accept `(Collection<PatternEntry>, Level)`. `PatternEntry(PatternSlotRef, ItemStack)` stores the supplied stack reference, so copy a mutable stack yourself when a retained snapshot is required. Null/empty stacks or a null level resolve to no outputs; non-pattern items are not automatically reported as invalid. Search normalizes its filter using `Locale.ROOT`.

## 5. Compatible pattern-terminal registration

Register the exact client screen class name during Client Setup:

```java
event.enqueueWork(() -> PatternTerminalIntegrationApi.register(
        ResourceLocation.fromNamespaceAndPath("examplemod", "pattern_terminal"),
        PatternTerminalIntegrationApi.Family.AE2_PATTERN_ACCESS,
        "examplemod.client.gui.ExamplePatternAccessScreen"));
```

Available layout families:

| `Family` | Requirements |
|---|---|
| `AE2_PATTERN_ACCESS` | The screen must extend the AE2 Pattern Access Terminal and preserve its slot-row and machine-header layout |
| `EXTENDEDAE_PATTERN_ACCESS` | The screen must extend the ExtendedAE terminal and preserve its corresponding layout |

A compatible registered terminal receives duplicate and invalid-pattern filtering, Quick Move, box selection, the right-click context menu, and machine-group Cut/Paste controls. Duplicate, invalid-pattern, and Quick Move modes are mutually exclusive.

AE2-family screens inherit the dedicated second toolbar row used by the built-in Pattern Access Terminal, keeping the localized title and search field unobstructed. ExtendedAE-family screens retain their existing top-row control layout.

Built-in registrations already cover:

- AE2 Pattern Access Terminal;
- AE2WTLib Wireless Pattern Access Terminal;
- ExtendedAE Extended Pattern Access Terminal;
- ExtendedAE Wireless Extended Pattern Access Terminal.

Registration IDs must be unique, and `screenClassName` must be the exact runtime class name rather than a superclass name.

`registrations()` exposes a snapshot; `supports(Object screen, Family)` and `supports(String screenClassName, Family)` query exact registrations. A registered base class does not automatically register every subclass.

Fully custom row models cannot obtain the feature by registration alone. They should use `PatternDuplicateApi`, `PatternBatchMoveApi`, and `PatternQuickMoveSession` directly in their own UI implementation.

## 6. Atomic pattern batch movement

### Implementing the server menu extension

```java
public final class ExamplePatternMenu extends AbstractContainerMenu
        implements PatternBatchMoveApi.MenuExtension {

    @Override
    public PatternBatchMoveApi.Result movePatterns(
            ServerPlayer player,
            PatternBatchMoveApi.Request request) {
        // 1. Verify that the player can still access the terminal.
        // 2. Re-read and validate every source pattern.
        // 3. Validate target machines, slots, and capacity.
        // 4. Snapshot every source and target before committing.
        // 5. Restore all slots when any operation fails.
        return PatternBatchMoveApi.Result.success(movedCount);
    }
}
```

### Registering a handler for an external menu

Menus that cannot implement `MenuExtension` directly can register a server handler:

```java
event.enqueueWork(() -> PatternBatchMoveApi.registerMenuHandler(
        ResourceLocation.fromNamespaceAndPath("examplemod", "pattern_menu"),
        100,
        new PatternBatchMoveApi.MenuHandler() {
            @Override
            public boolean supports(AbstractContainerMenu menu) {
                return menu instanceof ExamplePatternMenu;
            }

            @Override
            public PatternBatchMoveApi.Result movePatterns(
                    ServerPlayer player,
                    AbstractContainerMenu menu,
                    PatternBatchMoveApi.Request request) {
                return executeAtomicMove(
                        player, (ExamplePatternMenu) menu, request);
            }
        }));
```

`MenuExtension` takes precedence over registered handlers. Higher-priority handlers are checked first, with ties ordered by ID. The first handler whose `supports(menu)` returns `true` owns the request; a failure does not fall through to another handler. IDs must be unique, and `registeredMenuHandlers()` returns a snapshot.

### Sending a client request

```java
PatternBatchMoveApi.requestMove(
        menu.containerId,
        selectedSources,
        targetContainerIds,
        preferredTargetSlot);
```

Fields and limits:

| Field | Meaning |
|---|---|
| `sources` | Source `PatternSlotRef` values; `1..512` |
| `targetContainerIds` | Candidate target machine container IDs; `1..128` |
| `preferredTargetSlot` | Preferred destination slot; use `-1` for automatic placement |

Client data is untrusted. The server handler must revalidate the menu ID, player access, source contents, target capacity, and same-source targets, then guarantee all-or-nothing behavior.

The built-in `PatternAccessTermMenu` handler uses `PatternDuplicateApi.isInvalidPattern(...)` to skip unresolvable encoded patterns before planning the transaction. Those patterns remain in their original slots, while every remaining valid source is still committed atomically. Custom handlers can adopt the same policy when they need matching behavior.

`PatternBatchMoveApi` catches handler runtime exceptions and returns `APPLY_FAILED`, but a custom handler remains responsible for restoring any inventory state it modified before throwing.

Use the provided `Result.success(...)` and `Result.failure(...)` factories so moved counts and failure reasons remain internally consistent.

`execute(ServerPlayer, Request)` returns `Result` synchronously on the server. `Request(int menuId, List<PatternSlotRef> sources, List<Long> targetContainerIds, int preferredTargetSlot)` copies both lists, requires a non-negative menu ID and a preferred slot of at least `-1`; `copySources(Collection)` and `copyTargets(Collection)` expose the same nonempty size checks. `Failure` is one of `NONE`, `INVALID_MENU`, `INVALID_SOURCE`, `INVALID_TARGET`, `SAME_TARGET`, `NOT_ENOUGH_SPACE`, or `APPLY_FAILED`. Failure results move zero patterns. The built-in client payload reports the server result as a system message; `requestMove(...)` itself returns void.

## 7. Custom client Quick Move sessions

`PatternQuickMoveSession` is client-only. Create one instance for each open terminal screen:

```java
private final PatternQuickMoveSession quickMove =
        new PatternQuickMoveSession();

@Override
public void onClose() {
    quickMove.clear();
    super.onClose();
}
```

Typical input lifecycle:

1. Call `setEnabled(true)` to enter Quick Move mode.
2. Call `beginSelection(...)` when the left mouse button is pressed.
3. Call `drag(...)` while the pointer moves.
4. Call `finishSelection(...)` when the button is released.
5. Call `renderSelectionBox(...)` and `renderSelectedSlots(...)` during rendering.
6. Call `cutSelectedPattern(...)` or `cutGroup(...)` to populate the cut buffer.
7. Call `paste(...)` to send the server-authoritative move request.
8. Call `setEnabled(false)` or `clear()` when the mode or screen closes.

`PatternQuickMoveSession` never modifies server inventory directly. The screen must maintain the `Map<PatternSlotRef, PatternSlotRef>` that maps displayed slots back to their original source slots after client-side filtering or sorting.

Disabling the session clears selection and the cut buffer. `clear()` clears buffered state without changing `enabled()`; use `setEnabled(false)` when leaving Quick Move mode. A normal box selection replaces the previous selection; `beginSelection(..., true)` subtracts from the existing selection, and ordinary individual clicks toggle one slot. Exceeding the batch-move bounds does not submit an oversized request.

`enabled()`, `selectedCount()`, `cutCount()`, `hasCutBuffer()` and `isSelected(PatternSlot, Map<PatternSlotRef, PatternSlotRef>)` expose session state. `cutGroup(Collection<PatternContainerRecord>)` returns the buffered count; `paste(int, List<Long>, int)` returns whether a request was sent, not whether the server committed it. `finishSelection` and rendering accept `Collection<Slot>`, but selectable entries must still be AE2 `PatternSlot` instances. Mouse/selection-box coordinates are screen coordinates; selected-slot overlays use menu-local coordinates and the screen's usual GUI translation.

## 8. Network-item context-menu extensions

Starting with `1.0.5`, built-in item-action menus use their own configurable binding, **Open Item Actions Menu**, defaulting to **Alt + right-click**. Pattern Quick Move Cut/Paste uses **Open Pattern Quick Move Menu**, defaulting to **right-click**. Both bindings honor NeoForge modifiers and GUI context. The old shared binding is retained for pattern Quick Move, so a saved right-click mapping does not overwrite the new item-action default. In enabled mode compatible registered screens receive this separation automatically; registering menu entries does not change either binding. Custom screens own their input routing and must keep the two actions separate. No built-in key bindings or menu actions are installed in off mode.

Register entry providers during Client Setup:

```java
event.enqueueWork(() -> NetworkItemContextMenuApi.register(
        ResourceLocation.fromNamespaceAndPath("examplemod", "inspect_item"),
        100,
        context -> {
            if (!context.key().getId().getNamespace().equals("examplemod")) {
                return List.of();
            }
            return List.of(new NetworkItemContextMenuApi.Entry(
                    Component.literal("Copy and inspect"),
                    NetworkItemContextMenuApi.Context::copyId));
        }));
```

Providers are evaluated whenever the menu opens and may inspect `key()`, `storedAmount()`, `requestableAmount()`, and `craftable()`. Higher priorities run first, ties are ordered by registration ID, duplicate IDs are rejected, and a failing provider is logged and skipped.

`EntryProvider.createEntries(Context)` returns a list; null lists and entries are skipped. `Entry(Component label, Consumer<Context> action)` requires both arguments, and `activate(Context)` invokes that client action. `registrations()` returns the registration snapshot and `entries(Context)` builds a fresh immutable list of custom entries. A context belongs to the current menu invocation and must not be treated as a durable server inventory handle.

`Context` exposes `extractOne()`, `extractStack()`, `extractAmount(long)`, `requestCraft()`, `copyName()`, `copyId()`, and `searchSameMod()`. A third-party action with its own server mutation must send a dedicated payload and revalidate the active menu, permissions, resource key, and amount; the client-side menu entry is never authoritative.

## 9. Provider scheduling-batch callbacks

Providers that need to observe an AE2 crafting CPU scheduling batch can implement the interface on the actual provider instance:

```java
public final class ExampleProvider
        implements MolecularBalancedBatchProvider {
    private KeyCounter[] currentBatch;

    @Override
    public void appliedenhancements$beginBalancedBatch(
            KeyCounter[] firstInputs) {
        currentBatch = firstInputs;
        // Create a batch queue or transaction context.
    }

    @Override
    public void appliedenhancements$endBalancedBatch() {
        try {
            flushBatch();
        } finally {
            currentBatch = null;
        }
    }
}
```

Lifecycle guarantees:

- The begin callback runs before the first `pushPattern` for that provider in one AE2 CPU scheduling pass.
- Later pushes to the same provider in the pass belong to the same batch.
- Every successful begin callback is paired with exactly one end callback, including exceptional push or scheduling exits.
- `firstInputs` is a defensive snapshot of the first attempted pattern inputs.
- A begin callback does not guarantee that the provider will accept the first push.

The default `appliedenhancements$beginAdaptiveBatch(...)` implementation delegates to `appliedenhancements$beginBalancedBatch(...)`; existing implementations do not need to override both methods.

The built-in callback scope currently belongs to the native AE2 CPU. AdvancedAE quantum cycle support does not by itself provide this separate scheduling-batch callback API. An independent CPU must explicitly provide equivalent pairing if it wants to support these callbacks; implementing the provider interface does not automatically increase batch size or enable smart multiplication.

Implementations should release batch state in a `finally` block and should not retain the input snapshot after the batch ends unless they make their own copy.

## KubeJS boundary

KubeJS is supported only for adding item IDs to the infinite-storage-cell tag. There is no KubeJS API for:

- AELIS planner sessions;
- encoded-pattern Java resolver registration;
- pattern-terminal screen registration;
- network-item context-menu registration;
- atomic batch movement handlers;
- provider scheduling-batch callbacks.

These features require AE2 Java types, client UI integration, or server-authoritative transactional validation and must be implemented by a Java mod.

## Pre-release integration checklist

Custom CPUs must verify their real admission, rollback and cancellation boundaries.

- [ ] Imports are limited to the stable API packages.
- [ ] Optional compatibility classes cannot load when Applied Enhancements is absent.
- [ ] Disabled startup uses native AE2 planning, menus, saves and traffic even when the addon calls the public API. Enabled startup is tested separately with matching client and server settings.
- [ ] Client APIs are referenced only from client classes and Client Setup.
- [ ] Registration IDs use the integrating mod's namespace and are unique.
- [ ] AELIS planner instances are not shared across calculations or threads.
- [ ] Normal planner fallback continues through another planner or AE2's native path.
- [ ] Custom plans use the return value of `attachToPlan` or `copyMetadata` to retain the AELIS source label and cycle metadata.
- [ ] Requested-output seed tests verify the full new output plus borrowed-seed return, and reject orders with real missing inputs.
- [ ] Batch movement revalidates every client-supplied field on the server.
- [ ] Batch movement restores every source and target after failure.
- [ ] `PatternQuickMoveSession` is cleared when its screen closes.
- [ ] Custom network-item menu server actions revalidate every client-supplied field.
- [ ] Infinite markers are applied only to storage implementations that are already infinite.
- [ ] The integration has been tested with AE2 `19.2.17` and the target modpack on both client and server.
