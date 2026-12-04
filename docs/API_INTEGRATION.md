# Applied Enhancements API Integration Guide

[中文文档](API_INTEGRATION_ZH.md)

[Exact CPU execution](#exact-cpu-execution) · [Shared batch execution](#shared-batch-execution)

Applied Enhancements `1.2.0` for Minecraft `1.21.1` builds against AE2 `19.2.18` and retains
the `[19.2.17,)` dependency range. Public API
signatures use AE2 types. The internal hooks for CPU displays are separate compatibility code. Verify them in a running game after changing dependencies.

This guide covers dependency declarations, public APIs, registration, and client and server integration for NeoForge mod authors.

## Startup mode and API calls

AELIS is off by default. Choose how to turn it on according to when you need it.

1. To set the startup default, edit `config/appliedenhancements-common.toml`. In the existing `[crafting.aelis]` section, set `enable_automatic_planner = true`.
2. To change a running server, use `/aelis true` or `/aelis false` as an operator. Use `/aelis` to check the current setting.
3. To enable AELIS from your mod, call `AelisPlannerControlApi.setEnabled(true)` during mod initialization or on the logical server thread before creating a planner or starting an exact calculation. Use `AelisPlannerControlApi.isEnabled()` to check the effective setting. Pass `false` to switch it off.

The command and API apply to the whole process and leave the config file unchanged. An API override made before the first config load survives that load. The next common config reload uses the value saved in the file. A remote client follows the server's setting and cannot change it with a local API call.

Both modes keep the same hooks and network codec registered. The switch controls whether new calculations can start with AELIS. Calculations that already started, existing AELIS plans and CPU jobs, and saved cycle state keep their planning or execution support.

In the grid-aware build of `1.2.0`, register a `Predicate<IGrid>` with `AelisPlannerControlApi.registerGridProvider` during common setup to control planning by network. Once registered, at least one provider must accept the requesting grid, regardless of the global switch. With no providers, the global setting applies. The logical server checks the grid before taking the inventory snapshot. Use `AelisPlannerControlApi.isEnabled(grid)` to check that grid. `/aelis` reports the global setting.

Since `1.2.0`, call `AelisPlannerControlApi.isAelisAdmitted(CraftingCalculation calculation)`
after the calculation constructor has fully returned to read its construction-time admission snapshot.
The public `AelisCalculationAdmission.aelis$isAelisAdmitted()` bridge reads the existing snapshot.
Later setting changes preserve it, and individual attempts can still fall back to AE2.
`isEnabled()` reads the current effective switch. Null or a missing bridge returns false.

| What you call while AELIS is off | What to do with the result |
|---|---|
| `AelisCraftingPlanner.tryExecute` or legacy `MaxFastCraftingPlanner.tryExecute` | Continue the host's original planning path when `shouldFallback()` is true. The disabled result has `applied() == false` and `fallbackCategory() == INTEGRATION_DISABLED`, with the diagnostic `integration_disabled`. It reports no error or branch failure, runs no callbacks, and leaves the tree, inventory, and missing-item counter unchanged. Create a fresh planner after enabling AELIS if you previously created one while it was off. |
| Either overload of `AelisExactCraftingService.begin` | Handle `IllegalStateException` at the call site. It is thrown **synchronously**, before a future is returned or work starts. This also applies to zero and to amounts that fit in a `long`. If your integration allows a native fallback and the amount fits, call AE2's `ICraftingService` yourself. The exact service never truncates the amount or starts a native request for you. |
| Plan and cycle helpers | `attachToPlan` and `attachExecutionMetadata` return the original plan unchanged for new work. Keep using `preparePlan` and `copyMetadata` with existing AELIS plans. Input guards and batch limits still apply when you pass an existing cycle controller. |
| Terminal, pattern, and item actions | You can still register integrations and read the registration lists. Terminal `supports` returns false, and these integrations skip resolvers, menu providers, and AE2's pattern decoder. Quick Move cannot be enabled and `paste` returns false. `PatternBatchMoveApi.requestMove` sends nothing. `execute` returns a failed `Result` with `Failure.INVALID_MENU` and zero patterns moved. |

The rest of this guide assumes **AELIS is enabled** unless noted. The configuration reference describes the switch's effects on planning, CPU execution and saves, storage, UI, networking, and optional mods. [Configuration reference](../CONFIGURATION.md#what-the-master-switch-covers)

## Compatibility baseline

| Component | Version / validation baseline | Notes |
|---|---:|---|
| Minecraft | `1.21.1` | Game range `[1.21.1]` |
| Java | `21` | Compilation and runtime target |
| NeoForge | `21.1.248` | Development runtime. Declared range `[21.1.220,)` |
| Applied Energistics 2 | `19.2.18` | Declared range `[19.2.17,)`. Public signatures directly reference AE2 types |
| Applied Enhancements | `1.2.0` | Version covered by this guide |

Submit a BigInteger plan through the usual crafting service and check the CPU's submission result. There is no universal CPU capability check before submission. AE2's standard `long` fields carry compatibility values and can be capped at `Long.MAX_VALUE`. The legacy `isPreviewOnly` marker only signals this saturation. It leaves `simulation()` and the CPU's submission result unchanged. A successful submission to an unadapted CPU does not establish that the CPU can execute the exact quantities. Read those quantities on the server with `AelisExactCraftingPlanApi.read(plan)` and preserve them with `AelisCycleExecutionApi.copyMetadata` if you replace the plan.

Use `AelisExactCraftingPlanApi.getBytes(plan)` to read the whole plan's storage estimate as a `BigInteger`. Planning keeps fractional byte costs until it rounds up the total. If exact bytes are unavailable, the API returns the native byte count as a `BigInteger`. `copyMetadata` preserves the exact total, and the server sends it for the confirmation screen's title. The estimate adds no CPU capability check.

Only the packages below are part of the stable integration surface.

```text
com.appliedenhancements.api
com.appliedenhancements.api.client
```

The packages and classes below are internal. They carry no source or binary compatibility guarantees.

- `com.appliedenhancements.mixin`
- `com.appliedenhancements.client`
- `com.appliedenhancements.runtime`
- `com.appliedenhancements.integration`
- `com.github.appliedenhancements`
- Bridges, payloads, constants, and other classes outside the public API packages

## Exact planning and metadata

Start the calculation on the server thread with AELIS enabled and a requester connected to the grid. Call `AelisExactCraftingService.begin(level, requester, request)` with an `AelisCraftingRequest`, or pass `(level, requester, output, amount)` directly with a `BigInteger` amount. The API has no 256-digit limit. A non-positive amount yields an empty order. Handle that case before reading the metadata snapshot, which requires positive output.

The request factory defaults to `REPORT_MISSING_ITEMS`. To request `CRAFT_LESS`, construct an `AelisCraftingRequest` with that strategy. If AE2 retries with a smaller amount, that attempt uses its own exact request context. Continue when the future completes and keep the server thread free while the calculation runs.

```java
var request = AelisCraftingRequest.of(outputKey, new BigInteger("10000000000000000000"));
Future<ICraftingPlan> pending = AelisExactCraftingService.begin(level, requester, request);
// On a worker thread, after completion. Handle get() failures in your caller.
ICraftingPlan plan = pending.get();
AelisPlanMetadata metadata = AelisExactCraftingPlanApi.read(plan);
AelisExecutionRequirement requirement = metadata.executionRequirement();
```

Use the read-only snapshot to get the final output, bytes, crafted and missing quantities, stock used, infinite inputs, complete pattern counts, planner path, and `projectionSaturated` flag. For an ordinary plan the API converts native `long` values to `BigInteger`. That conversion cannot recover precision already lost. Use the exact pattern counts as the full task list. For material maps, exact values override individual entries in the native counts.

Check `requirement.requiresExactExecution()` to see whether output, pattern counts, stock used, infinite inputs, or total crafted quantities exceed `Long.MAX_VALUE`, or whether the plan marks its projections as saturated. If only bytes or missing amounts exceed the limit, `requiresExactMetadata()` is true and `requiresExactExecution()` is false. Both queries describe the quantities in the plan. The CPU still decides whether to accept the job. In new integrations, use this structured requirement. The legacy `requiresExactExecution(plan)` checks only final output, stock used, and pattern counts.

When `Result.shouldFallback()` is true, use `fallbackCategory()` to decide how to handle it. AELIS and legacy MaxFast both return a stable `AelisFallbackReason`. Unknown reasons map to `OTHER`, errors to `INTERNAL_ERROR`, and success or branch failure to `NONE`. Keep the original diagnostic text for logs.

On an AELIS-enabled grid, `crafting.aelis.enable_big_integer_planning` controls the arithmetic used by automatic planning. Explicit exact service requests retain full precision with either value. The exact service rejects requests from ineligible grids.

## Development dependency

Applied Enhancements does not yet publish a separate Maven API artifact. Put the release JAR in your project's `libs` directory and add it to your Gradle dependencies with `compileOnly`.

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

If your integration unconditionally loads Applied Enhancements API classes, declare a required dependency in `neoforge.mods.toml`.

```toml
[[dependencies.yourmod]]
modId="appliedenhancements"
type="required"
versionRange="[1.1.9,)"
ordering="AFTER"
side="BOTH"
```

If all API references are isolated behind an optional compatibility layer, declare an optional dependency.

```toml
[[dependencies.yourmod]]
modId="appliedenhancements"
type="optional"
versionRange="[1.1.9,)"
ordering="AFTER"
side="BOTH"
```

Optional integrations must isolate every API reference in classes that are loaded only when Applied Enhancements is present.

```java
if (ModList.get().isLoaded("appliedenhancements")) {
    AppliedEnhancementsCompat.register();
}
```

A runtime Mod ID check is not sufficient when a main mod class, field, method signature, or static initializer directly references this API. Such references can still cause `NoClassDefFoundError` before the check executes.

## API overview

The table shows where and when to call the main APIs. Some operations in the shared `api` package are client-only. See the previous sections for exact requests and plan metadata.

| API | Side | Recommended lifecycle | Purpose |
|---|---|---|---|
| `AelisCraftingPlanner` | Server | Once per AE2 crafting calculation | Invokes AELIS explicitly |
| `MaxFastCraftingPlanner` (deprecated) | Server | Existing `1.0.3` integrations only | Retains the old planner interface, callbacks and result signatures while delegating to AELIS |
| `AelisCycleExecutionApi` | Server | CPU submission and execution | Attaches, copies, and reads cycle metadata. Detects compatible CPUs |
| `AelisCycleExecutionPlan` | Server | Lifetime of one crafting plan | Describes proven cycle steps, seed floors, and protected keys |
| `AelisCycleSeedPolicy` | Server | Set when constructing a cycle plan | Selects minimum-seed preservation or maximum-throughput behavior |
| `AelisCycleRuntimeController` | Server | Lifetime of one running CPU job | Enforces cycle order and final-output retention |
| `AelisCycleAwareCpu` | Server | Implemented by a custom CPU | Declares support for AELIS cycle execution |
| `AelisCpuExecutionOwner` / `AelisCpuExecutionApi` | Server | CPU selection, submission and execution | Declares and queries CPU ownership of task and material ledgers |
| `AelisCycleRuntimeAccess` | Server | Lifetime of the current CPU job | Exposes the live cycle controller shared with persistence and returns |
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
| Planner and cycle CPU | Calculate on the logical-server calculation's owning thread. Mutate a running controller on its CPU's server thread | Results, callbacks, plans and snapshots are Java objects, not automatic network messages. A custom CPU owns its persistence and client status synchronization |
| Pattern output resolver | Register once during Common Setup on both physical client and dedicated server. Use the caller's `Level` | Registries are local to each process. Matching registrations keep client filtering and server-side invalid-pattern checks consistent |
| Pattern-terminal and context-menu registrations | Register once during Client Setup. Isolate screen classes from dedicated-server class loading | Registrations and actions stay on the client. Server changes use validated helpers or the integration's own validated payload |
| Batch movement | Register server handlers during Common Setup. Call `requestMove` on the client or `execute` on the server | There is no public result callback or future. Observe authoritative menu updates, or provide your own result protocol |
| Infinite-cell item tag | Load server data-pack tags and query after tags are available | Minecraft synchronizes item tags. The Java marker interface only identifies a type in the local process |

Use the same Applied Enhancements build on both sides. Both modes require payload protocol `13` and share the AE2 `CraftingStatus` extension. The server synchronizes its live setting on login and after changes. Other payloads carry calculation progress, planner labels, exact material and storage totals, and an on-demand crafting graph of up to 512 material nodes, 2048 edges and 512 KiB. Exact pattern counts, registrations and CPU execution state stay on the server.

Registration APIs expose immutable snapshots but no unregister or replace operation. Do not register again on world load, screen opening, or every connection. Planner callbacks run in the calculation's context, possibly on worker threads. Schedule UI or world work onto its owning thread.

### Migrating from the 1.0.3 planner API

`MaxFastCraftingPlanner` remains as a deprecated compatibility facade for integrations compiled against `1.0.3`, including its `PauseCheckpoint`, `ProgressListener`, `Result`, `createConfigured(...)`, `create(...)` and `tryExecute(...)` signatures. It delegates planning to AELIS and does not restore the old implementation or rename the current UI/configuration back to MAX_FAST.

Its factory signatures remain `createConfigured(PauseCheckpoint, ProgressListener)` and `create(int, int, PauseCheckpoint, ProgressListener)`. `NO_PAUSE`, `ProgressListener.NONE`, all five progress callbacks and the eleven `Result` components retain their `1.0.3` types. This facade has no `ICraftingService` factory overload and is not scheduled for removal by its current deprecation annotation.

Use `AelisCraftingPlanner` for new development. When migrating source, update the planner type and its nested callback/result types together. They are distinct Java API types. Use the AELIS overload accepting `ICraftingService` when exact cycle candidates need recovery, and follow the cycle-plan submission and CPU protocol below. Legacy class linkage does not imply that an independent CPU has opted into the newer phase protocol.

## 1. AELIS planner

### Core rules

- Enable AELIS before creating your planner. Both explicit and automatic planning check the live setting. Always handle `shouldFallback()`.
- Create one `AelisCraftingPlanner` instance for each AE2 crafting calculation.
- The same instance may be reused for the real and simulated attempts of that calculation.
- Planner instances are not thread-safe and must not be shared across calculation roots or parallel threads.
- The API operates on AE2 crafting-tree internals, so Applied Enhancements must be loaded and its corresponding Mixins must be active.

### Creating a planner

Call `createConfigured` to use the server's node and compilation limits.

```java
AelisCraftingPlanner planner = AelisCraftingPlanner.createConfigured(
        AelisCraftingPlanner.NO_PAUSE,
        AelisCraftingPlanner.ProgressListener.NONE);
```

Call `create` to supply your own limits and progress callbacks.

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

The complete factory set is `createConfigured(PauseCheckpoint, ProgressListener)`, its overload with a final `ICraftingService`, `create(int, int, PauseCheckpoint, ProgressListener)`, and its overload with a final `ICraftingService`. Pass null for an unused pause point or listener. Passing a null service skips recovery from the raw service index. The planner can still use the existing crafting tree. `ProgressListener` also exposes `compilationStep()`.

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
with `error()` and `fallbackCategory() == INTERNAL_ERROR`. The host can continue
the calculation. The wrapper restores `missingItems` and built candidate states
before returning. Missing integration/context also returns a fallback result.
`InterruptedException` and other `Error` subclasses restore attempt state and
propagate so cancellation and fatal failures retain their meaning. A non-null
`branchFailure()` remains an AE2 branch failure.

Progress callbacks run in the calculation context and must not mutate live world
or UI state off its owning thread. A recoverable callback failure follows the
same fallback contract. Use the stable category for handling and the original
reason/error for diagnostics. Do not parse a message as an API protocol.

### Secondary outputs and optional rewrites

Item/fluid byproducts are valid outputs and retain separate material quantities.
If a candidate optimization or external wrapper cannot be represented, retain
the complete original tasks and continue with the native/compatible path. Do not
construct a reduced single-output plan just to avoid an optional integration.
This recovery does not create missing seeds/materials or waive dispatch ownership.

Always retain the return value of `attachToPlan`, `copyMetadata` and `preparePlan`.
Read the complete exact task map through the public metadata API. Do not merge
it with the long projection. Replanning is required when recipe semantics
or cyclic work changes. Unreadable scaled rewrites restore the original exact
work. Native smart-doubling preserves wrapper identity and exact remainders.

### Native smart doubling

`AelisSmartDoublingApi` provides read-only classifications, available since `1.1.1`
at both compile time and runtime.

| Query | Result |
|---|---|
| `isExternallyManaged(IPatternDetails pattern)` | True when EAEP's per-pattern `eap$allowScaling()` switch is enabled or the pattern is an existing supported EAEP/Useless scaled wrapper. Null returns false |
| `isExternallyManagedProvider(ICraftingProvider provider)` | True for the optional Useless smart-provider marker. Null returns false |

Query current pattern state on its owning scheduling thread. A true result means
preserve the external wrapper's identity and task counts, bypassing only a second
local multiplier. False permits ordinary local batching. Installing an addon alone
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
This classification does not guarantee the wrapper is readable or dispatch will succeed.
Keep the original exact tasks when the wrapper cannot be fully reconciled.

Optional wrapper adapters read `getOriginal()` and the native multiplier without
requiring or adding the internal `AelisScaledPattern` interface. Reconciliation matches each original layer against the exact task keys before
unwrapping further, and accumulates nested factors with `BigInteger`. Definition-based
fallback matches uniquely identified unscaled tasks. Exact task metadata preserves native
splits when their weighted sum matches source work. A mismatched
finite projection is repaired with an exact remainder. Unreadable or unrecognized
rewrites restore the original exact tasks. Saturated long previews retain a
BigInteger ledger, so bypassing another scale never truncates requested output.
Unknown wrappers are not inferred from class names or an installed provider mod.

Reflection discovery is cached per class, while enabled state is read for each
decision. The API performs no network/storage scans or per-tick whole-network scans.
New addon contracts require an adapter or the established native ABI. Keep client
and server builds aligned.

### Historical Applied wrappers

Since `1.2.0`, `AelisSmartDoublingApi.readAppliedScale(IPatternDetails pattern)` returns
`Optional<AelisSmartDoublingApi.Scale>` for one historical Applied `AelisScaledPattern` layer.
`original()` returns the original `IPatternDetails` reference and `multiplier()` its positive `long` factor.
The query reuses the existing scale resolver and remains available while AELIS is disabled.
Null, other patterns and externally managed patterns return empty. An unreadable Applied layer throws
`IllegalStateException`. The loader should preserve tasks and materials and suspend recovery.
When loading old tasks, callers handle nested layers one at a time and multiply their `BigInteger`
task counts by each layer's factor. Native third-party wrappers retain their ownership and identity.

### Planner provenance and cycle metadata for direct API calls

With the master on, a successful explicit request preserves the `AELIS` source label for ordinary and cyclic plans. A disabled-mode fallback does not label or modify a native plan.

For terminal orders above `Long.MAX_VALUE`, pass the AE2 calculation root and the current attempt's `long` amount to `tryExecute`. The call matching the original request uses the terminal's full `BigInteger` quantity. A successful plan carries the exact output, material quantities, and byte estimate. Native fallback and reduced AE2 attempts use the amount supplied by the host for that attempt.

When the requested output is also a cycle's startup seed, the solver may borrow only the proven missing startup amount from stock hidden by AE2's output-ignore operation. The borrowed amount is recorded as real plan input and must be returned in addition to the requested new output under both `PRESERVE_MINIMUM` and `MAX_THROUGHPUT`. Ordinary recipes still ignore existing output stock. Rejected branches and unsuccessful attempts restore borrowed inventory and extraction accounting. Missing real seeds or other materials still prevent submission.

In enabled mode, direct API calls can produce cyclic plans, preserve seeds and submit to supported CPUs. Use the overload accepting `ICraftingService` when recursion-hidden candidates must be recovered.

```java
var planner = AelisCraftingPlanner.createConfigured(
        AelisCraftingPlanner.NO_PAUSE,
        AelisCraftingPlanner.ProgressListener.NONE,
        grid.getCraftingService());
```

After `tryExecute(...)` returns `applied() == true`, the native `CraftingSimulationState.buildCraftingPlan(...)` method already includes the AELIS source label and any cycle metadata. Attach them explicitly when constructing a custom plan, including an ordinary plan.

```java
ICraftingPlan plan = buildCustomPlan();
plan = AelisCycleExecutionApi.attachToPlan(inventory, plan);
```

`attachToPlan` requires a non-null simulation state. If either simulation-state
integration bridge is unavailable, it returns the original plan unchanged. Call it
only after a successful attempt. Check the returned plan with `getPlan` and
`AelisExactCraftingPlanApi.read` to see what metadata is available before selecting
an execution path.

Copy metadata when replacing a plan without changing its cyclic patterns or firing counts.

```java
ICraftingPlan replacement = buildReplacementPlan(plan);
replacement = AelisCycleExecutionApi.copyMetadata(plan, replacement);
```

Always use the returned plan. In enabled mode the API may wrap a custom implementation. These methods carry over the cycle schedule, seed policy, exact materials, tasks and output, and planner path. The target keeps its native accounting fields. For extended execution, use the exact data and the normalized tasks. The API removes quantity wrappers from cyclic patterns and multiplies their factors back into the craft counts. Ordinary wrappers stay in place. Replan if cyclic structure or counts change. These calls do not acquire manual inventory reservations or override the master switch.

## 2. Cycle-aware CPU execution

Submit plans carrying the AELIS source label through AE2's crafting service. The service selects a CPU
using the complete plan before deciding execution ownership. Explicit and automatic selection share
this submission point.

Since `1.2.0`, a CPU or its execution logic that manages its own task and material ledgers implements
`AelisCpuExecutionOwner` and declares ownership through `aelis$ownsExecution()`.
`AelisCpuExecutionApi.ownsExecution(ICraftingCPU)` queries the CPU and a native cluster's execution
logic, including idle CPUs. Ownership stays consistent across admission, execution and restoration.
The CPU still checks plan requirements, capacity, permissions and cycle support, and reports rejection
through the normal submission result.

A self-managed CPU receives the real plan, original requester and action source, retaining its task
ledger, inventory and scheduling budget. Native CPUs use their built-in integration. CPUs requiring
managed execution receive a reservation job, with real materials and progress held by the worker.
Existing managed orders restore to their original workers until completion. Independent CPUs share
cycle protection and acceptance transactions through `AelisBatchExecutionContext`.

Custom cycle executors also implement `AelisCycleAwareCpu` and create a controller for each cycle
plan as shown below.

```java
var cyclePlan = AelisCycleExecutionApi.getPlan(plan).orElse(null);
if (cyclePlan != null) {
    var runtime = AelisCycleRuntimeController.withCyclePhase(cyclePlan);
}
```

`AelisCycleExecutionPlan.seedPolicy()` selects cross-order behavior. `PRESERVE_MINIMUM` keeps `minimumSeeds()` active after the compressed schedule. `MAX_THROUGHPUT` does not reserve a post-order seed floor. Phase-aware execution still waits for tracked cycle outputs under either policy.

On the native AE2 CPU, each cycle scheduling pass exposes just one eligible pattern and the count allowed in that pass. Batch executors may keep their own acceleration if they honor that task count, take the advertised inputs from the CPU inventory supplied for this pass, post native waiting outputs, and debit the task only on acceptance. Do not cache a task or inventory across passes. The CPU accounts for the actual debit without counting provider API commits twice. When substitute costs cannot prove a safe bulk limit, only one guarded recipe's inputs are made available. Ordinary jobs are unchanged. Executors using a private task or return ledger still need explicit integration.

Follow these steps while the cycle controller is protecting seeds.

- Only the cycle pattern at `currentStep()` can run.
- Call `canDispatch(patternDefinition, possibleInputKeys)` before dispatching ordinary or cyclic work.
- Call `patternDispatched(patternDefinition, crafts)` for the active cycle step using its accepted craft count. Skip this call for ordinary prerequisites and work after the cycle schedule.
- Call `recordReturned(key, settledAmount)` after settling a real return. Skip simulated insertions. On an AE2-style CPU, use the actual decrease in waiting output. A standalone order can send final output back to ME even when its link accepts zero.
- Use `requiredRetainedAmount(key)` or `maximumConsumableAmount(key, currentlyStored)` to keep ordinary work from using stock below the current seed minimum.
- Use `amountToRetain(key, incoming, currentlyStored)` before routing final output to the requester.
- Save `snapshot()` with the execution plan and restore through `withCyclePhase(plan, state)`.

Complete plans retrieved through `getPlan`, `attachToPlan`, or `copyMetadata` receive `phase()` metadata containing ordinary prerequisites and actual cycle outputs. After explicitly opting in through `withCyclePhase`, `canDispatch` blocks unrelated ordinary work during this phase while allowing necessary prerequisites. `isComplete()` still means cyclic steps have been dispatched. `isCyclePhaseComplete()` additionally requires tracked outputs to return. Defer job cleanup until this phase completes even if the requested output has already been delivered, so final seed-restoration steps can finish. Custom persistence must retain `phase()` and the state's `exactPendingOutputs()` and `exactRemainingCrafts()` to avoid saturation loss, and restore through `withCyclePhase(plan, state)`.

The existing `new AelisCycleRuntimeController(plan)` and `(plan, state)` constructors retain legacy concurrent dispatch without a return barrier, so existing third-party CPUs that do not call `recordReturned` will not stall after upgrading. CPU integrations opting into `withCyclePhase` must also settle output returns and defer completion cleanup. Existing plan and state constructors remain available.

`getPlan(ICraftingPlan)` returns an `Optional<AelisCycleExecutionPlan>` and prepares missing phase metadata when the available graph is sufficient. Use the returned cycle plan. Any phase metadata inferred by this call is added to the returned value. If required patterns cannot be recovered, `phase()` can remain null and legacy scheduling is retained. The controller factory cannot reconstruct missing patterns by itself.

| Public cycle type | Data and validation |
|---|---|
| `AelisCycleExecutionPlan` | The full constructor takes `List<Step> steps`, `Map<AEKey, Long> minimumSeeds`, `Set<AEKey> protectedKeys`, `AelisCycleSeedPolicy seedPolicy`, nullable `Phase phase`. Steps must be nonempty. Amount entries must be positive. Collections are copied |
| `Step` | `AEKey patternDefinition`, positive `long crafts`, `Map<AEKey, Long> inputsPerCraft`, `Set<AEKey> selfReplenishingInputs`, positive `BigInteger exactCrafts`. `crafts` is `min(exactCrafts, Long.MAX_VALUE)`. The original four-argument long constructor and the four-argument BigInteger overload coexist. Every input belongs to `protectedKeys`. Self-replenishing keys belong to the step's inputs |
| `Phase` | `Set<AEKey> prerequisitePatterns`, `Map<AEKey, Map<AEKey, Long>> outputsPerPattern`. Each output amount is for a single craft. A non-null phase must contain an output-map entry for every scheduled pattern definition |
| `AelisCycleRuntimeController.State` | `int stepIndex`, `long remainingCrafts`, `Map<AEKey, Long> pendingOutputs`, `BigInteger exactRemainingCrafts`, `Map<AEKey, BigInteger> exactPendingOutputs`. The long count and map values are saturated compatibility projections of the exact fields and must match them. `State(int, long)` creates empty pending maps. Completed state uses `stepIndex == steps.size()` and `exactRemainingCrafts().signum() == 0` |
| `AelisCycleAwareCpu` | Default `supportsAelisCycleExecution()` returns true. `AelisCycleExecutionApi.supports(ICraftingCPU)` checks the capability. It does not install hooks |

The three-argument plan constructor retains `MAX_THROUGHPUT`. The four-argument constructor accepts a policy and starts without phase metadata. `State` retains `State(int, long)` and `State(int, long, Map<AEKey, Long>)`. Exact restoration uses `State(int, BigInteger, Map<AEKey, BigInteger>)`. `patternDefinitions()` lists cyclic definitions. `runtime.plan()`, `isCyclePattern(AEKey)`, `currentStep()`, `remainingCrafts()` and `exactRemainingCrafts()` support dispatch inspection. `canDispatch` does not itself extract or validate inventory.

`withCyclePhase(plan, state)` validates `state.exactPendingOutputs()` against already dispatched work. Completed steps contribute their full `step.exactCrafts()`, the current step contributes only `step.exactCrafts().subtract(state.exactRemainingCrafts())`, and future steps contribute nothing. Every pending key must be explainable by those outputs, with a positive amount no greater than their total exact production. A null `phase()` requires an empty pending map. The legacy constructors discard phase metadata and pending-output entries. Use `withCyclePhase(plan, state)` to load a phase-aware saved job.

Make returned products available for subsequent cyclic dispatch, using `amountToRetain` to retain final-output material needed by remaining cycles. Batch size is the minimum supported by all current inputs, `remainingCrafts()`, and the provider's safe limit. Use `remainingCrafts()` as a bounded long dispatch window. Total remaining work and pending-output accounting use BigInteger. Per-dispatch material quantities and the existing long retention helpers retain their long limits. Advance by the actual dispatched count. Do not fix batches to initial seed stock or add unplanned work.

On a native AE2 CPU, AELIS bounds the task at the tick's dispatch call, including batchers that do not call `executeCrafting`. AELIS advances by the accepted crafts debited from that task before settling the batch's returns.

Planning derives the startup seed vector from the cycle dispatch schedule and counts stock consumed by downstream recipes in the job's ME inputs. Under `PRESERVE_MINIMUM`, the plan covers the requested output and retains the minimum startup vector. Keep the reserve in the CPU inventory until normal job cleanup returns it to ME storage, and deliver the full requested quantity.

When AE2 prunes a recursive branch, the planner also recovers the ordinary recipes supplying consumables to that branch. It uses available stock first and schedules the upstream work for the balance. A missing startup seed or an unavailable raw ingredient still appears as a shortage.

When a provider can return products during `pushPattern`, register the expected items in the CPU's waiting inventory before calling the provider. Keep those entries for delayed returns. If the provider refuses the push, roll back only that push's outstanding quantities so returns from earlier accepted work stay settled.

Do not implement only the marker interface. A CPU that advertises the capability but ignores ordering, protected inputs, final-output retention, or persistence can still deadlock.

The built-in native and quantum CPU integrations support no-output completion for marked Data Energistics order packages with both automatic planning and direct API submission. Quantum CPUs record only the actual package output registered after successful dispatch. Native CPUs align DE's existing completion records with batch counts. Settling a virtual package still requires the cycle phase to finish before job cleanup. Manual cancellation remains immediate. If your CPU implements virtual outputs, record virtual completion with DE's semantics. Do not create physical packages or use the amount accepted by the requester as the completion record.

### Public CPU integration helpers

Use `AelisCycleExecutionApi` in your CPU to prepare plans, take inputs with cycle protection, and save and restore runtime state. You do not need to import classes from `runtime`.

| Method | Contract |
|---|---|
| `ICraftingPlan preparePlan(ICraftingPlan plan)` | Returns the plan to submit, with cyclic quantity wrappers normalized and metadata retained/prepared. Always use the returned plan |
| `AelisCycleRuntimeController getRuntime(ICraftingCPU cpu)` | Added in 1.2.0. Returns the current job's live controller or null, including native restored jobs. Third-party CPUs can implement `AelisCycleRuntimeAccess` |
| `DispatchScope openDispatchScope(Supplier<AelisCycleRuntimeController> runtime)` | Added in 1.2.0. Binds a live query for a synchronous scheduling pass on this thread. The supplier must be non-null and may return null for ordinary jobs. Close nested scopes in reverse order to restore the outer scope |
| `AelisCycleRuntimeController currentRuntime()` | Added in 1.2.0. Reads the controller bound to the current scheduling pass |
| `List<ICraftingProvider> getUnwrappedProviders(CraftingService service, IPatternDetails pattern)` | Added in 1.2.0. Snapshots providers with AELIS wrapping suspended, preserving provider identity and restoring the outer scope afterward. Protect delivery through the shared transaction |
| `Map<AEKey, Long> getCyclicCraftAmounts(ICraftingPlan plan)` | Read-only amounts the plan produces in cycles. Empty when absent. Keep these totals separate from the runtime waiting outputs |
| `ICraftingInventory guardInputs(AelisCycleRuntimeController runtime, AEKey patternDefinition, ICraftingInventory inventory)` | Nullable runtime is allowed and returns the original inventory. A null result means dispatch is forbidden. Use the returned inventory for the entire extraction, including additional batch inputs and rollback |
| `long dispatchedCrafts(AelisCycleRuntimeController runtime, AEKey patternDefinition, KeyCounter[] inputs)` | Actual firing count represented by aggregated inputs for the active cycle step. Returns zero for non-current work. Inputs and holders must be non-null and each protected input must imply the same complete positive count within the remaining step |
| `CompoundTag writeRuntime(AelisCycleRuntimeController runtime, HolderLookup.Provider registries)` | Serializes the plan, phase and pending-output state of a non-null runtime |
| `Optional<AelisCycleRuntimeController> readRuntime(CompoundTag tag, HolderLookup.Provider registries)` | Restores supported runtime formats, including legacy v1. Empty indicates missing, invalid or unsupported state. Do not silently resume a job that had saved cycle metadata as an ordinary order |

`getRuntime` returns the object shared with CPU persistence and return accounting. Use it on the
CPU's host thread and query again after job changes. Native execution logic implements
`AelisCycleRuntimeAccess`. CPUs with other execution logic implement the interface on the CPU
and delegate to their current job. `getUnwrappedProviders` takes AE2's `CraftingService`, which
provides `getProviders`, and preserves other mods' provider lookup semantics.

Call `preparePlan` before constructing the CPU's task map. Reading `getPlan` alone does not replace that map. A guarded inventory belongs to one extraction attempt and cannot be cached across pattern changes or runtime advancement. `dispatchedCrafts` does not advance the controller. A step with no protected inputs is valid, but this helper cannot infer its actual firing count. The host must provide a verified count bounded by `remainingCrafts()` before calling `patternDispatched`.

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

For each insertion, retain the job's waiting-inventory reference before calling host code, because that code may finish the job. After a real insertion, report `max(0, min(offeredAmount, waitingBefore - waitingAfter))` to `recordReturned`. Never report simulation results or count the same returned output twice. These helpers do not install CPU callbacks, submit jobs, or implement third-party virtual-output completion automatically.

### Shared batch execution

If your CPU owns the scheduling and the provider can accept several independent copies of one fixed-input recipe at once, use `AelisCpuBatchExecutor.tryDispatch(...)` on the CPU's scheduling thread. It tries to send at least two copies in one call. Keep other dispatches on that CPU from starting until the call finishes, including dispatches triggered by provider callbacks.

1. Pass the job's cycle controller (or `null` for a regular job), the pattern, the live CPU stock and waiting-output counter, the level and the energy source. Set `maximumCrafts` to the smallest limit from the remaining task count, the CPU's budget for the tick, and the provider's capacity.
2. Give the executor a `Delivery.push(pattern, inputs, crafts, own)` callback. It receives the chosen count and the scaled quantities for each input slot. The provider must take all the inputs or leave them all with the CPU. Call `own.run()` as soon as the provider takes ownership, before any further cleanup.
3. In `Accounting.accepted(crafts, outputs, remainders)`, deduct the accepted count from the job, handle changes to the live waiting counter, and save the CPU's updated state. The executor adds expected outputs and returned containers to that counter **before** calling the provider, so immediate returns can settle against it. Do not post those amounts again or advance the cycle a second time. The accounting callback still runs if delivery throws after ownership has transferred. Handle that error without resending the accepted work.
4. If the call returns `0`, no work was committed. You can try the existing guarded single-copy path. A positive return is the accepted recipe count from one provider push. Your CPU still handles actual returns, retention of final output for later cycle steps, persistence, and virtual-output completion.

Each input slot must have exactly one valid candidate with a positive amount and multiplier. The executor limits the batch by current stock, the cycle step, energy, and room in the `long` waiting counter for both outputs and returned containers. Only stock already on hand can fund the batch. If the provider declines, the executor removes the unfulfilled waiting entries for this attempt and refunds inputs through the same inventory view.

If you already submit jobs through `ICraftingService.submitJob`, keep that entry point. It recognizes the AELIS origin of plans, including successful direct planner API results. The native CPU uses its own stock and task records. For eligible jobs requiring managed execution, the service can reserve the selected CPU and the original job's byte capacity with a standard requester job waiting for a unique emitted key. The reservation uses no recipes or ingredients. A managed worker owns the real stock, tasks, requester link, and waiting outputs. The selected CPU must accept standard requester jobs and expose its active job. Treat unavailable capacity as a submission failure. Jobs that need quantities beyond the native `long` ledger bypass this reservation path and still need an exact executor.

With an eligible NeoECOAE parallel provider, one accepted push can run several fixed-input copies even if the CPU has only one operation left. The built-in batch dispatch stays within the protected cycle step and uses stock already on hand. It tries the guarded single-copy path when it cannot safely batch. Plans from other planners keep their existing behavior.

For a provider with a different delivery protocol, use `AelisBatchExecutionContext` to share cycle protection between input extraction and dispatch. An independent CPU calls `AelisBatchExecutionContext.acquire(runtime, patternDefinition, source)` with the job's cycle controller or `null` for ordinary inventory access. Native scheduling hooks can call `acquire(patternDefinition, source)` to use the current controller.

1. If `inventory()` returns `null`, skip the attempt. Limit the count with `maximumCrafts()` and check stock, capacity, and permissions yourself. Use the returned inventory for the first extraction, further batch inputs, and refunds. Acquiring it again can reset the cycle budget. If `hasCycleProtection()` is true, keep infinite inputs subject to the same guards.
2. Register the CPU's expected returns so they are visible if the provider returns products during the call. Before transferring the inputs, open `beginDispatch(actualInputs, actualCrafts)` to validate the cycle phase, actual count and protected inputs. A zero-input pattern can pass an empty array with a verified positive count. A nested `beginProviderDispatch` reuses the outer transaction when the runtime, pattern, and input array match. Pass the same array.
3. Call `accepted()` when the provider takes ownership. A provider committing through an API can call `acceptCurrentDispatch()` at that point. Keep that acceptance even if later cleanup throws. Close the transaction on every path. If it closes without acceptance, the cycle accounting rolls back. Clear this attempt's unfulfilled CPU waiting entries and refund any finite inputs you still own through the same inventory view. Closing a nested handle leaves rollback to the outer transaction.

Keep extraction, ownership confirmation, return callbacks during the push, and transaction closing on the same scheduling thread. Get a fresh context for each attempt. Account for each actual return once, including byproducts.

### Exact CPU execution

If your CPU runs exact orders itself, keep the total work and remaining delivery in `BigInteger` and send smaller batches through the provider's `long` interface. Use `AelisExactCraftingPlanApi.executionRequirement(plan)` to see which quantities need exact handling before you choose an execution path.

1. Build the task list from `AelisExactCraftingPlanApi.getPatternTimes(plan)`. Use it as a complete replacement for the `long` task list to avoid double-counting. Read the requested delivery amount with `getFinalOutputAmount(plan)` or `read(plan)`. Use `AelisCycleExecutionApi.getExactCyclicCraftAmounts(plan)` to get cycle production separately from total crafted output. These maps and the snapshot from `read(plan)` are read-only.
2. Limit each dispatch to a `long`-sized batch with room for stock already owned by the CPU and outputs still in flight. Deduct only the count the provider actually accepted. Keep all item and fluid byproducts in the output ledger. Infinite inputs are virtual supply and cannot be added back as physical stock on a refund.
3. Initialize `AelisExactOutputProgress` with the exact amount left to deliver. Call `delivered(actualAmount)` after a real delivery for the amount actually accepted. Skip simulated insertions. Use `window()` when you need a `long` delivery limit. It caps the remaining amount at `Long.MAX_VALUE`. Save `remaining()` as a decimal string and restore it as a `BigInteger`. Also save pattern definitions that can be resolved on load. If restoration fails, reject or cancel the job safely and preserve its materials.
4. To expose progress, return the exact remaining delivery from `AelisExactCraftingCpu.aelis$getRemainingOutput()`, or `null` when no exact job is active. For `aelis$getPendingOutputs()`, multiply each pattern's unissued count by its per-craft outputs and sum by resource key. Use the in-flight ledger for `aelis$getActiveOutputs()`. The optional maps can use their default empty values if the host displays its native status. The status interface does not grant submission or execution support.

If you write a planner, call `AelisExactCraftingPlanApi.attachExecutionMetadata(plan, output, tasks, infiniteInputs)` and keep the returned plan. Pass the positive exact output amount, the complete task map after any wrapping or scaling, and the exact infinite-input map. Null or non-positive output, null maps, and entries with a null key, null quantity, or non-positive quantity leave the original plan unchanged. An empty task map preserves the native tasks. `getPatternTimes` uses the native task counts when no nonempty exact task map is present. Check the native smart doubling query before applying a multiplier. When you replace a plan with equivalent work, use the plan returned by `AelisCycleExecutionApi.copyMetadata(source, target)`. [Native smart doubling](#native-smart-doubling)

## 3. Infinite storage markers

### Item tag

Item-backed storage cells should prefer the public tag.

```text
#appliedenhancements:infinite_storage_cells
```

Create this resource in the integrating mod.

```text
src/main/resources/data/appliedenhancements/tags/item/infinite_storage_cells.json
```

For example, this file marks an item cell and a fluid cell.

```json
{
  "replace": false,
  "values": [
    "examplemod:infinite_item_cell",
    "examplemod:infinite_fluid_cell"
  ]
}
```

Java integrations can reuse the tag key or query a stack.

```java
TagKey<Item> tag = InfiniteStorageCells.ITEM_TAG;
boolean marked = InfiniteStorageCells.isMarked(stack);
```

`isMarked` returns false for a null or empty stack. The runtime marker has no methods and must be implemented by the storage inventory itself. Implementing it only on the cell item does not mark the mounted inventory.

KubeJS can also add items to the tag.

```javascript
ServerEvents.tags('item', event => {
  event.add('appliedenhancements:infinite_storage_cells', [
    'examplemod:infinite_item_cell'
  ])
})
```

### Runtime marker

Special AE2 `StorageCell` implementations that cannot be associated reliably with an item can also implement the marker interface.

```java
public final class ExampleInfiniteInventory
        implements StorageCell, InfiniteStorageCellMarker {
    // StorageCell implementation omitted.
}
```

With both the master and `storage.infinite.enable_listing_limit_bypass` enabled, the marker opts the cell into unlimited extraction and infinite planning supply for keys it permits extracting. A simulation probe through the mounted wrapper preserves key and source checks. Actual extraction does not deplete the marked backing cell. Listings retain the compact `9.2E` sentinel. Turning off just the bypass preserves the cell's original supply rules. Unmarked finite cells are never inferred to be infinite from their amounts.

## 4. Third-party encoded patterns and pattern filters

### Registering an output resolver

Register once from Common Setup through `enqueueWork`.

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

Follow these rules when writing a resolver.

- Higher priorities execute first. Equal priorities are ordered by registration ID.
- A `ResourceLocation` can be registered only once.
- Return an empty list when the resolver does not handle the item. The API then tries the next resolver.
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

Integrations with their own stable grouping key can use the generic overload.

```java
Set<PatternSlotRef> duplicates =
        PatternDuplicateApi.findDuplicateSlots(customSlotToKeyMap);
```

For `PatternSlotRef.containerId()`, use the server ID AE2 assigns to the machine container. Menu slot indices are invalid here. A reference is valid only while the current terminal remains open.

Its constructor is `PatternSlotRef(long containerId, int slot)`. `slot` must be non-negative. Constructing the record does not establish that the container or slot exists or that the player can access it.

`PatternDuplicateApi.isInvalidPattern(...)` reports encoded patterns that neither AE2 nor a registered custom output resolver can resolve. `outputMatchesSearch(...)` checks the localized display names of all resolved output keys against a lowercase filter.

The direct query methods are `resolveOutputs(ItemStack, Level)`, `primaryOutput(ItemStack, Level)`, `isInvalidPattern(ItemStack, Level)`, and `outputMatchesSearch(ItemStack, Level, String)`. `registeredOutputResolvers()` returns a registration snapshot. `findDuplicateSlots` accepts either `(Collection<PatternEntry>, Level)` or `Map<PatternSlotRef, K>`. `findInvalidSlots` and `indexPrimaryOutputs` accept `(Collection<PatternEntry>, Level)`. `PatternEntry(PatternSlotRef, ItemStack)` stores the supplied stack reference, so copy a mutable stack yourself when a retained snapshot is required. Null/empty stacks or a null level resolve to no outputs. Non-pattern items are not automatically reported as invalid. Search normalizes its filter using `Locale.ROOT`.

## 5. Compatible pattern-terminal registration

Register the exact client screen class name during Client Setup.

```java
event.enqueueWork(() -> PatternTerminalIntegrationApi.register(
        ResourceLocation.fromNamespaceAndPath("examplemod", "pattern_terminal"),
        PatternTerminalIntegrationApi.Family.AE2_PATTERN_ACCESS,
        "examplemod.client.gui.ExamplePatternAccessScreen"));
```

Choose the family that matches your screen layout.

| `Family` | Requirements |
|---|---|
| `AE2_PATTERN_ACCESS` | The screen must extend the AE2 Pattern Access Terminal and preserve its slot-row and machine-header layout |
| `EXTENDEDAE_PATTERN_ACCESS` | The screen must extend the ExtendedAE terminal and preserve its corresponding layout |

A compatible registered terminal receives duplicate and invalid-pattern filtering, Quick Move, box selection, the right-click context menu, and machine-group Cut/Paste controls. Duplicate, invalid-pattern, and Quick Move modes are mutually exclusive.

AE2-family screens inherit the dedicated second toolbar row used by the built-in Pattern Access Terminal, keeping the localized title and search field unobstructed. ExtendedAE-family screens retain their existing top-row control layout.

The following terminals already have built-in registrations.

- AE2 Pattern Access Terminal
- AE2WTLib Wireless Pattern Access Terminal
- ExtendedAE Extended Pattern Access Terminal
- ExtendedAE Wireless Extended Pattern Access Terminal

Use a unique registration ID and pass the exact runtime class name in `screenClassName`.

`registrations()` exposes a snapshot. `supports(Object screen, Family)` and `supports(String screenClassName, Family)` query exact registrations. A registered base class does not automatically register every subclass.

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

Menus that cannot implement `MenuExtension` directly can register a server handler.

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

`MenuExtension` takes precedence over registered handlers. Higher-priority handlers are checked first, with ties ordered by ID. The first handler whose `supports(menu)` returns `true` owns the request. A failure does not fall through to another handler. IDs must be unique, and `registeredMenuHandlers()` returns a snapshot.

### Sending a client request

```java
PatternBatchMoveApi.requestMove(
        menu.containerId,
        selectedSources,
        targetContainerIds,
        preferredTargetSlot);
```

Keep request fields within these limits.

| Field | Meaning |
|---|---|
| `sources` | `1..512` source `PatternSlotRef` values |
| `targetContainerIds` | `1..128` candidate target machine container IDs |
| `preferredTargetSlot` | Preferred destination slot. Use `-1` for automatic placement |

Client data is untrusted. The server handler must revalidate the menu ID, player access, source contents, target capacity, and same-source targets, then guarantee all-or-nothing behavior.

The built-in `PatternAccessTermMenu` handler uses `PatternDuplicateApi.isInvalidPattern(...)` to skip unresolvable encoded patterns before planning the transaction. Those patterns remain in their original slots, while every remaining valid source is still committed atomically. Custom handlers can adopt the same policy when they need matching behavior.

`PatternBatchMoveApi` catches handler runtime exceptions and returns `APPLY_FAILED`, but a custom handler remains responsible for restoring any inventory state it modified before throwing.

Use the provided `Result.success(...)` and `Result.failure(...)` factories so moved counts and failure reasons remain internally consistent.

`execute(ServerPlayer, Request)` returns `Result` synchronously on the server. `Request(int menuId, List<PatternSlotRef> sources, List<Long> targetContainerIds, int preferredTargetSlot)` copies both lists, requires a non-negative menu ID and a preferred slot of at least `-1`. `copySources(Collection)` and `copyTargets(Collection)` expose the same nonempty size checks. `Failure` is one of `NONE`, `INVALID_MENU`, `INVALID_SOURCE`, `INVALID_TARGET`, `SAME_TARGET`, `NOT_ENOUGH_SPACE`, or `APPLY_FAILED`. Failure results move zero patterns. The built-in client payload reports the server result as a system message. `requestMove(...)` itself returns void.

## 7. Custom client Quick Move sessions

`PatternQuickMoveSession` is client-only. Create one instance for each open terminal screen.

```java
private final PatternQuickMoveSession quickMove =
        new PatternQuickMoveSession();

@Override
public void onClose() {
    quickMove.clear();
    super.onClose();
}
```

Follow this input sequence for an open screen.

1. Call `setEnabled(true)` to enter Quick Move mode.
2. Call `beginSelection(...)` when the left mouse button is pressed.
3. Call `drag(...)` while the pointer moves.
4. Call `finishSelection(...)` when the button is released.
5. Call `renderSelectionBox(...)` and `renderSelectedSlots(...)` during rendering.
6. Call `cutSelectedPattern(...)` or `cutGroup(...)` to populate the cut buffer.
7. Call `paste(...)` to send the server-authoritative move request.
8. Call `setEnabled(false)` or `clear()` when the mode or screen closes.

`PatternQuickMoveSession` never modifies server inventory directly. The screen must maintain the `Map<PatternSlotRef, PatternSlotRef>` that maps displayed slots back to their original source slots after client-side filtering or sorting.

Disabling the session clears selection and the cut buffer. `clear()` clears buffered state without changing `enabled()`. Use `setEnabled(false)` when leaving Quick Move mode. A normal box selection replaces the previous selection. `beginSelection(..., true)` subtracts from the existing selection, and ordinary individual clicks toggle one slot. Exceeding the batch-move bounds does not submit an oversized request.

`enabled()`, `selectedCount()`, `cutCount()`, `hasCutBuffer()` and `isSelected(PatternSlot, Map<PatternSlotRef, PatternSlotRef>)` expose session state. `cutGroup(Collection<PatternContainerRecord>)` returns the buffered count. `paste(int, List<Long>, int)` only tells you whether the client sent the request. Check server updates to learn whether it succeeded. `finishSelection` and rendering accept `Collection<Slot>`, but selectable entries must still be AE2 `PatternSlot` instances. Mouse/selection-box coordinates are screen coordinates. Selected-slot overlays use menu-local coordinates and the screen's usual GUI translation.

## 8. Network-item context-menu extensions

Starting with `1.0.5`, built-in item-action menus use their own configurable binding, **Open Item Actions Menu**, defaulting to **Alt + right-click**. Pattern Quick Move Cut/Paste uses **Open Pattern Quick Move Menu**, defaulting to **right-click**. Both bindings honor NeoForge modifiers and GUI context. The old shared binding is retained for pattern Quick Move, so a saved right-click mapping does not overwrite the new item-action default. In enabled mode compatible registered screens receive this separation automatically. Registering menu entries does not change either binding. Custom screens own their input routing and must keep the two actions separate. The key bindings stay registered when AELIS is off. The public menu API skips custom entry providers and ignores entry activation in this mode.

Register entry providers during Client Setup.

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

`EntryProvider.createEntries(Context)` returns a list. Null lists and entries are skipped. `Entry(Component label, Consumer<Context> action)` requires both arguments, and `activate(Context)` invokes that client action. `registrations()` returns the registration snapshot and `entries(Context)` builds a fresh immutable list of custom entries. A context belongs to the current menu invocation and must not be treated as a durable server inventory handle.

`Context` exposes `extractOne()`, `extractStack()`, `extractAmount(long)`, `requestCraft()`, `copyName()`, `copyId()`, and `searchSameMod()`. A third-party action with its own server mutation must send a dedicated payload and revalidate the active menu, permissions, resource key, and amount. The client-side menu entry is never authoritative.

## 9. Provider scheduling-batch callbacks

Providers that need to observe an AE2 crafting CPU scheduling batch can implement the interface on the actual provider instance.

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

The callbacks follow these rules.

- The begin callback runs before the first `pushPattern` for that provider in one AE2 CPU scheduling pass.
- Later pushes to the same provider in the pass belong to the same batch.
- Every successful begin callback is paired with exactly one end callback, including exceptional push or scheduling exits.
- `firstInputs` is a defensive snapshot of the first attempted pattern inputs.
- A begin callback does not guarantee that the provider will accept the first push.

The default `appliedenhancements$beginAdaptiveBatch(...)` implementation delegates to `appliedenhancements$beginBalancedBatch(...)`. Existing implementations do not need to override both methods.

The built-in callback scope currently belongs to the native AE2 CPU. AdvancedAE quantum cycle support does not by itself provide this separate scheduling-batch callback API. An independent CPU must explicitly provide equivalent pairing if it wants to support these callbacks. Implementing the provider interface does not automatically increase batch size or enable smart multiplication.

Implementations should release batch state in a `finally` block and should not retain the input snapshot after the batch ends unless they make their own copy.

## KubeJS boundary

KubeJS is supported only for adding item IDs to the infinite-storage-cell tag. The following features have no KubeJS API.

- AELIS planner sessions
- Encoded-pattern Java resolver registration
- Pattern-terminal screen registration
- Network-item context-menu registration
- Atomic batch movement handlers
- Provider scheduling-batch callbacks

These features require AE2 Java types, client UI integration, or server-authoritative transactional validation and must be implemented by a Java mod.

## Pre-release integration checklist

Custom CPUs must verify their real admission, rollback and cancellation boundaries.

- [ ] Imports are limited to the stable API packages.
- [ ] Optional compatibility classes cannot load when Applied Enhancements is absent.
- [ ] With AELIS off, new native requests use AE2 and explicit planning declines. Enable AELIS before starting an exact calculation. Verify that the server synchronizes subsequent changes.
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
