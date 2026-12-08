# Applied Enhancements API 接入文档

[English documentation](API_INTEGRATION.md)

[大整数 CPU 执行](#大整数-cpu-执行) · [共享投料事务](#共享投料事务)

适用于 Minecraft `1.21.1` 的 Applied Enhancements `1.2.1` 默认使用 AE2 `19.2.18`，声明 `[19.2.17,)` 依赖范围，
公开 API 使用 AE2 类型。CPU 显示用的内部钩子属于独立的兼容代码，更新依赖后请实际运行验证。

本文面向 NeoForge 模组作者，涵盖依赖声明、公开 API、注册以及客户端和服务端接入。

## 启动模式与接口调用

AELIS 默认关闭。按需要选择开启方式。

1. 想让 AELIS 随游戏启动，就编辑 `config/appliedenhancements-common.toml`，在已有的 `[crafting.aelis]` 段落中设为 `enable_automatic_planner = true`。
2. 想在服务器运行期间切换，管理员可执行 `/aelis true` 或 `/aelis false`。只想查看当前设置时，执行 `/aelis`。
3. 想从自己的模组开启 AELIS，就在模组初始化时或逻辑服务端线程调用 `AelisPlannerControlApi.setEnabled(true)`，再创建规划器或发起精确计算。用 `AelisPlannerControlApi.isEnabled()` 查询实际生效的设置。传入 `false` 可以关闭。

命令和 API 都会修改整个进程的当前设置，不会写入配置文件。首次加载配置时会保留此前通过 API 设置的值。下次重载通用配置时，重新采用文件中保存的值。远程客户端以服务器的设置为准，在客户端调用 API 无法修改服务器的设置。

开关切换后，已注册的钩子和网络编解码器保持不变。开关决定新的计算能否使用 AELIS。已经受理的计算、已有的 AELIS 计划和 CPU 订单，以及存档中的循环状态，仍可按原方式规划或执行。

在支持按网络启用 AELIS 的 `1.2.0` 构建中，模组可在通用初始化时调用 `AelisPlannerControlApi.registerGridProvider` 注册 `Predicate<IGrid>`。注册后，无论全局开关如何，只有至少一个判定返回 true 的网络可用 AELIS。没有注册判定时沿用全局设置。逻辑服务端在读取合成库存快照前检查发起请求的网络。用 `AelisPlannerControlApi.isEnabled(grid)` 查询该网络能否受理新的 AELIS 计算。`/aelis` 显示全局开关。

从 `1.2.0` 起，在计算构造器完全返回后，调用
`AelisPlannerControlApi.isAelisAdmitted(CraftingCalculation calculation)` 读取构造时保存的受理快照。
公共桥接口 `AelisCalculationAdmission.aelis$isAelisAdmitted()` 直接读取已有快照。
之后切换设置会保留该值，各次规划尝试仍可能回退到 AE2。
`isEnabled()` 查询当前生效的开关。传入 null 或缺少桥接口时返回 false。

| 关闭 AELIS 时的调用 | 如何处理结果 |
|---|---|
| `AelisCraftingPlanner.tryExecute` 或旧的 `MaxFastCraftingPlanner.tryExecute` | `shouldFallback()` 为 true 时，继续宿主原有的规划流程。关闭时 `applied() == false`，`fallbackCategory() == INTEGRATION_DISABLED`，诊断文本为 `integration_disabled`。调用不报告异常或分支失败，不触发回调，也不改动合成树、库存和缺料计数。如果规划器是在关闭时创建的，开启后请重新创建。 |
| `AelisExactCraftingService.begin` 的两个重载 | 在调用处处理 `IllegalStateException`。它会在返回 Future 或开始计算之前**同步抛出**，即使请求量为零或能用 `long` 表示也一样。如果你的接入允许回退且数量能用 `long` 表示，请自行调用 AE2 的 `ICraftingService`。精确服务不会截断数量或代为发起原生请求。 |
| 计划与循环辅助 API | 对新任务，`attachToPlan` 和 `attachExecutionMetadata` 原样返回计划。处理已有 AELIS 计划时，仍可使用 `preparePlan` 和 `copyMetadata`。传入已有的循环控制器时，取料保护与批量上限继续生效。 |
| 终端、样板与物品操作 | 可以照常注册和查看注册列表。终端 `supports` 返回 false，这些功能会跳过解析器、菜单提供器和 AE2 样板解码。快速移动无法启用，`paste` 返回 false。`PatternBatchMoveApi.requestMove` 不发包，`execute` 返回失败的 `Result`，原因为 `Failure.INVALID_MENU`，移动数量为零。 |

除另有说明外，下文都按 **AELIS 已开启**来介绍。开关对规划、CPU 执行与存档、存储、界面、网络和可选联动的影响见配置参考。[配置参考](../CONFIGURATION.md#总开关涵盖的改动)

## 兼容基线

| 组件 | 版本 / 验证基线 | 说明 |
|---|---:|---|
| Minecraft | `1.21.1` | 游戏范围 `[1.21.1]` |
| Java | `21` | 编译与运行目标 |
| NeoForge | `21.1.248` | 开发运行环境，声明范围 `[21.1.220,)` |
| Applied Energistics 2 | `19.2.18` | 声明范围 `[19.2.17,)`。公共接口直接引用 AE2 类型 |
| Applied Enhancements | `1.2.1` | 本文档对应版本 |

通过常规合成服务提交 BigInteger 计划，并检查 CPU 的提交结果。提交前没有统一的 CPU 能力检查。AE2 的标准 `long` 字段用于兼容，数量可能被限制在 `Long.MAX_VALUE`。旧的 `isPreviewOnly` 标记只表示发生了这种截顶，不会强制变成模拟计划，也不会改写 CPU 的提交结果。未经适配的 CPU 即使接受了订单，也不保证能按精确数量执行。服务端用 `AelisExactCraftingPlanApi.read(plan)` 获取精确数量。替换计划时，用 `AelisCycleExecutionApi.copyMetadata` 保留这些数量。

用 `AelisExactCraftingPlanApi.getBytes(plan)` 读取整份计划的存储字节估算，返回类型为 `BigInteger`。规划时会保留小数部分，算出总数后再向上取整。没有精确字节数时，接口会把原生字节数转为 `BigInteger`。`copyMetadata` 会保留精确总数，服务端也会把它同步到确认页标题。这个估算不会增加 CPU 能力检查。

只有下面两个包属于稳定的接入范围。

```text
com.appliedenhancements.api
com.appliedenhancements.api.client
```

以下内容属于内部实现，不承诺源码或二进制兼容。

- `com.appliedenhancements.mixin`
- `com.appliedenhancements.client`
- `com.appliedenhancements.runtime`
- `com.appliedenhancements.integration`
- `com.github.appliedenhancements`
- 其他未位于公共 API 包中的桥接类、载荷和常量

## 精确规划与元数据

先开启 AELIS，再用已接入 AE2 网络的请求方，在服务端线程发起计算。可以先构造 `AelisCraftingRequest`，再调用 `AelisExactCraftingService.begin(level, requester, request)`，也可以直接传入 `(level, requester, output, amount)`，其中 `amount` 为 `BigInteger`。API 没有 256 位数字限制。非正数会得到空订单，请先处理这种情况，因为读取元数据快照要求最终产量为正数。

请求工厂默认使用 `REPORT_MISSING_ITEMS`。需要 `CRAFT_LESS` 时，在构造 `AelisCraftingRequest` 时传入该策略。AE2 缩量重试时，每次尝试使用自己的精确请求上下文。等 Future 完成后再处理结果，计算期间不要阻塞服务端线程。

```java
var request = AelisCraftingRequest.of(outputKey, new BigInteger("10000000000000000000"));
Future<ICraftingPlan> pending = AelisExactCraftingService.begin(level, requester, request);
// 在工作线程中，等结果完成后读取。调用方需处理 get() 的异常。
ICraftingPlan plan = pending.get();
AelisPlanMetadata metadata = AelisExactCraftingPlanApi.read(plan);
AelisExecutionRequirement requirement = metadata.executionRequirement();
```

通过只读快照可以取得最终产量、字节数、待合成量、缺料量、库存用量、无限输入、完整样板次数、规划来源以及 `projectionSaturated` 标记。对于普通计划，接口会将原生 `long` 值转为 `BigInteger`，已经丢失的精度无法找回。精确样板次数是一份完整的任务表。材料数量则按条目覆盖，有精确值的条目使用精确值。

用 `requirement.requiresExactExecution()` 检查最终产量、样板次数、库存用量、无限输入或累计合成量是否超过 `Long.MAX_VALUE`，以及计划是否标记了兼容值截顶。如果只有字节数或缺料量超限，`requiresExactMetadata()` 为 true，`requiresExactExecution()` 为 false。这两个查询只描述计划中的数量，是否接受仍由 CPU 决定。新接入请使用这组查询。旧的 `requiresExactExecution(plan)` 只检查最终产量、库存用量和样板次数。

`Result.shouldFallback()` 为 true 时，用 `fallbackCategory()` 判断怎样处理。AELIS 和旧的 MaxFast 都会返回稳定的 `AelisFallbackReason` 分类。未知原因归为 `OTHER`，异常归为 `INTERNAL_ERROR`，成功或分支失败归为 `NONE`。原始诊断文本可以留给日志。

在启用 AELIS 的网络中，`crafting.aelis.enable_big_integer_planning` 控制自动规划的计算精度。显式调用精确服务时，两种取值都保留完整精度。精确服务会拒绝来自未启用 AELIS 网络的请求。

## 开发环境依赖

项目暂未单独发布 Maven API 包。把发行 JAR 放到自己项目的 `libs` 目录，再用 `compileOnly` 加入 Gradle 依赖。

```groovy
dependencies {
    // 接入方通常已经直接依赖 AE2；其类型出现在本模组的公共签名中。
    compileOnly "org.appliedenergistics:appliedenergistics2:19.2.18"

    // 仅用于编译，不要把 Applied Enhancements 打入自己的 JAR。
    compileOnly files("libs/appliedenhancements-1.2.1.jar")

    // 只有需要在开发运行环境中联调时才添加。
    runtimeOnly files("libs/appliedenhancements-1.2.1.jar")
}
```

如果接入代码会无条件加载公共 API，应在 `neoforge.mods.toml` 中声明硬依赖。

```toml
[[dependencies.yourmod]]
modId="appliedenhancements"
type="required"
versionRange="[1.1.9,)"
ordering="AFTER"
side="BOTH"
```

如果只在检测到本模组时加载独立兼容类，可以声明可选依赖。

```toml
[[dependencies.yourmod]]
modId="appliedenhancements"
type="optional"
versionRange="[1.1.9,)"
ordering="AFTER"
side="BOTH"
```

可选接入必须把所有 API 引用隔离到只有本模组已加载时才会触发类加载的兼容类中。

```java
if (ModList.get().isLoaded("appliedenhancements")) {
    AppliedEnhancementsCompat.register();
}
```

仅在运行时判断 Mod ID，但让主类字段、方法签名或静态初始化直接引用本 API，仍可能在缺少本模组时产生 `NoClassDefFoundError`。

## API 总览

下表说明主要 API 在哪一端、什么时候调用。共享的 `api` 包中也有只适用于客户端的操作。精确请求和计划元数据见上文。

| API | 侧别 | 推荐注册/调用阶段 | 用途 |
|---|---|---|---|
| `AelisCraftingPlanner` | 服务端 | 每次 AE2 合成计算 | 主动调用 AELIS 规划器 |
| `MaxFastCraftingPlanner`（已弃用） | 服务端 | 仅供已有 `1.0.3` 接入 | 保留旧规划器接口、回调和结果签名，内部委托 AELIS |
| `AelisCycleExecutionApi` | 服务端 | CPU 提交与执行阶段 | 附加、复制、读取循环元数据并检查 CPU 能力 |
| `AelisCycleExecutionPlan` | 服务端 | 单次合成计划生命周期 | 描述循环步骤、种子下限和受保护键 |
| `AelisCycleSeedPolicy` | 服务端 | 构造循环计划时指定 | 选择最小种子保留或最大吞吐策略 |
| `AelisCycleRuntimeController` | 服务端 | 单个 CPU 任务生命周期 | 约束循环顺序和最终产物暂存 |
| `AelisCycleAwareCpu` | 服务端 | 由自定义 CPU 实现 | 声明支持 AELIS 循环执行 |
| `AelisCpuExecutionOwner` / `AelisCpuExecutionApi` | 服务端 | 选 CPU、提交和执行期间 | 声明并查询 CPU 自主管理任务与材料的归属 |
| `AelisCycleRuntimeAccess` | 服务端 | CPU 当前订单生命周期 | 暴露与存档、回料共用的实时循环控制器 |
| `InfiniteStorageCellMarker` | 双端 | 运行时类型实现 | 标记运行时无限存储实现 |
| `InfiniteStorageCells` | 双端 | 数据包或运行时查询 | 公共无限磁盘物品标签 |
| `PatternDuplicateApi` | 双端可用 | Common Setup 注册 | 解析产物并查找重复或失效样板 |
| `PatternOutputResolver` | 双端可用 | Common Setup 注册 | 解析第三方编码样板产物 |
| `PatternTerminalIntegrationApi` | 客户端 | Client Setup 注册 | 接入兼容的样板终端界面 |
| `PatternBatchMoveApi` | 客户端与服务端 | Common Setup 注册服务端处理器 | 原子批量移动样板 |
| `PatternQuickMoveSession` | 仅客户端 | 每个打开的界面创建 | 管理框选、剪切缓存和覆盖层 |
| `NetworkItemContextMenuApi` | 仅客户端 | Client Setup 注册 | 扩展 ME 网络物品右键菜单 |
| `PatternSlotRef` | 双端 | 当前终端会话内 | 稳定标识机器容器和样板槽 |
| `MolecularBalancedBatchProvider` | 服务端 | Provider 类型实现 | 接收一次 CPU 调度批次的开始/结束回调 |

## 侧别、注册与同步

| 接入能力 | 注册与执行位置 | 同步约定 |
|---|---|---|
| 规划器与循环 CPU | 规划在该逻辑服务端计算所属线程执行。运行中控制器由 CPU 所属服务端线程修改 | 结果、回调、计划与快照都是 Java 对象，不自动发包。自定义 CPU 负责自己的持久化与客户端状态同步 |
| 样板产物解析器 | 在物理客户端与独立服务端的 Common Setup 各注册一次。使用调用方的 `Level` | 注册表只存在于本进程。两端注册应一致，保证客户端筛选与服务端失效样板校验一致 |
| 终端与右键菜单注册 | Client Setup 注册一次。客户端界面类与独立服务端类加载隔离 | 注册与动作留在客户端。服务端改动使用已验证的辅助操作或接入方自己的已验证载荷 |
| 批量移动 | Common Setup 注册服务端处理器。客户端调用 `requestMove`，服务端可调用 `execute` | 公共 API 没有结果回调或 Future。以服务端菜单更新为准，或由接入方增加结果协议 |
| 无限磁盘物品标签 | 服务端数据包加载物品标签，在标签可用后查询 | Minecraft 同步物品标签。Java 标记接口只用于识别本进程中的类型 |

客户端和服务端使用同一 Applied Enhancements 构建。两种状态都要求载荷协议 `13`，并使用相同的 AE2 `CraftingStatus` 扩展。登录和设置切换时同步服务器的实时值。其他载荷同步计算进度、规划来源、精确材料与存储数量，并按需传输合成图（每包最多 512 个材料节点、2048 条边、大小上限 512 KiB）。精确样板次数、注册表和 CPU 执行状态留在服务端。

注册 API 提供不可修改的快照，但没有注销或替换操作。不要在每次读档、打开界面或连接服务器时重复注册。规划回调在计算上下文中运行，可能位于工作线程。访问界面或世界时，应切换到对应所属线程。

### 从 1.0.3 规划器 API 迁移

`MaxFastCraftingPlanner` 作为已弃用兼容入口继续支持基于 `1.0.3` 编译的接入，包括原有 `PauseCheckpoint`、`ProgressListener`、`Result`、`createConfigured(...)`、`create(...)`、`tryExecute(...)` 签名。它将规划委托给 AELIS，不恢复旧实现，也不把当前界面或配置重新改名为 MAX_FAST。

工厂签名保持 `createConfigured(PauseCheckpoint, ProgressListener)` 和 `create(int, int, PauseCheckpoint, ProgressListener)`。`NO_PAUSE`、`ProgressListener.NONE`、全部五个进度回调及 `Result` 的十一个组件保持 `1.0.3` 的类型。该兼容入口没有 `ICraftingService` 工厂重载，当前弃用注解也未声明计划移除。

新接入使用 `AelisCraftingPlanner`。迁移源码时，规划器类型及其内部回调、结果类型应一起替换，它们是不同的 Java API 类型。需要恢复精确循环候选时使用带 `ICraftingService` 的 AELIS 重载，并遵守下述循环计划提交与 CPU 执行协议。旧类能正常链接不代表独立 CPU 已接入新的阶段执行协议。

## 1. AELIS 规划器

### 基本规则

- 创建规划器前先开启 AELIS。显式调用和自动规划都会检查当前设置。请处理 `shouldFallback()` 返回的结果。
- 每次 AE2 合成计算创建一个 `AelisCraftingPlanner` 实例。
- 同一计算的真实尝试与模拟尝试可以复用该实例。
- 实例不是线程安全的，不得跨计算根节点或并行线程共享。
- 该 API 使用 AE2 内部合成树类型，因此调用时必须确保 Applied Enhancements 已加载并且对应 Mixin 已生效。

### 创建规划器

调用 `createConfigured`，使用服务端设置的节点数和编译时间上限。

```java
AelisCraftingPlanner planner = AelisCraftingPlanner.createConfigured(
        AelisCraftingPlanner.NO_PAUSE,
        AelisCraftingPlanner.ProgressListener.NONE);
```

调用 `create`，传入你自己的上限和进度回调。

```java
AelisCraftingPlanner planner = AelisCraftingPlanner.create(
        100_000,
        2_000,
        () -> {
            // 可选的协作暂停点；需要取消时抛出 InterruptedException。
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

### 执行与回退

可以用 `createConfigured(PauseCheckpoint, ProgressListener)` 或 `create(int, int, PauseCheckpoint, ProgressListener)` 创建规划器。两种方法都提供在末尾增加 `ICraftingService` 的重载。请给 `maxNodes` 和 `compileBudgetMillis` 传入正数，非正数按 `1` 处理。不需要暂停点或监听器时可传 null。如果服务为 null，规划器不会从原始服务索引恢复候选，但仍会使用现有合成树。`ProgressListener` 还提供 `compilationStep()` 回调。

```java
AelisCraftingPlanner.Result result = planner.tryExecute(
        root,
        inventory,
        requestedAmount,
        simulation,
        missingItems);

if (result.branchFailure() != null) {
    // 这是 AE2 的终止分支失败，通常应继续向上抛出。
    throw result.branchFailure();
}

if (result.applied()) {
    // AELIS 已把本次请求应用到传入的模拟库存和缺失计数。
    return;
}

if (result.shouldFallback()) {
    // API 已恢复 missingItems 和候选状态，可以安全调用自己的规划器或 AE2 原生路径。
    runNativePlanner();
}
```

`Result` 中的 `fallbackReason`、`error`、节点统计和耗时用于诊断，不应把某个具体回退字符串当成稳定协议。`branchFailure` 非空时不属于普通兼容回退。

可恢复的 `RuntimeException`、`LinkageError` 会返回回退结果，保留 `error()`，
`fallbackCategory()` 为 `INTERNAL_ERROR`。接口在返回前恢复 `missingItems` 与已构建候选状态，
宿主可以继续计算。集成接口或上下文缺失也返回回退结果。`InterruptedException` 与
其他 `Error` 会在恢复尝试状态后向上传播。`branchFailure()` 仍表示 AE2 分支失败。

进度回调在计算上下文运行，不得跨线程修改世界或 UI。可恢复的回调失败采用同一回退契约。
按稳定分类决定处理方式，原始原因和异常仅作诊断，不解析消息字符串作为协议。

### 副产物与可选改写

物品、流体副产物是有效产物，材料数量分别保留。候选优化或外部包装不可表示时，
保留原始完整任务并继续原生/兼容路径，不能为了绕过可选接口而缩成单产物计划。
恢复不产生缺少的种子和材料，也不免除发配阶段的所有权契约。

必须保存 `attachToPlan`、`copyMetadata`、`preparePlan` 的返回值。通过公开元数据接口
读取完整精确任务表，不能与 long 投影叠加。配方语义或循环工作量改变时重新规划。
无法读取的倍率改写恢复原始精确工作量。原生智能倍增保留包装身份与精确尾数。

### 原生智能倍增

`AelisSmartDoublingApi` 提供只读分类查询，编译和运行均要求 `1.1.1` 或更高版本。

| 查询 | 结果 |
|---|---|
| `isExternallyManaged(IPatternDetails pattern)` | EAEP 每样板 `eap$allowScaling()` 开关启用，或已是受支持的 EAEP/无用之物倍率包装时返回 true。null 返回 false |
| `isExternallyManagedProvider(ICraftingProvider provider)` | Provider 带有可选的无用之物智能提供器标记时返回 true。null 返回 false |

在样板所属调度线程读取当前状态。返回 true 时保留外部包装身份和任务次数，只绕过
第二次本地倍率。false 时允许普通本地批量。仅安装附属不会启用绕过。两项查询均
不检查容量、材料所有权或执行能力。

```java
if (AelisSmartDoublingApi.isExternallyManaged(pattern)) {
    dispatchUnchanged(pattern, inputs);
} else {
    dispatchWithLocalBatching(pattern, inputs);
}
```

已识别的可选开关查询抛出 `RuntimeException` 或 `LinkageError` 时，保守地保留
外部管理分类，避免重复倍增。这不证明包装可读或派发成功。无法完整核对包装时，
保留原始精确任务。

可选包装适配器读取 `getOriginal()` 与原生倍率，不要求或附加内部 `AelisScaledPattern`
接口。重对账在继续解包前逐层匹配精确任务键，使用 `BigInteger` 累计嵌套倍率。
按 definition 的后备匹配仅匹配可唯一识别的未缩放任务。原生任务拆分的加权总和
等于源工作量时，精确元数据保留该拆分。有限投影不符时
补足精确余数，无法读取或识别的倍率改写恢复原始完整任务。long 预览饱和时仍保留
BigInteger 账本，绕过二次倍率不会截断请求产量。未知包装不能根据类名或提供器模组
已安装来推断。

反射发现按类缓存，每次决策重新读取开关。接口不扫描网络或存储，也不新增每 tick
全网扫描。新附属契约需要适配器或既有原生 ABI。客户端与服务端应使用同一构建。

### Applied 历史包装

从 `1.2.0` 起，`AelisSmartDoublingApi.readAppliedScale(IPatternDetails pattern)` 返回
`Optional<AelisSmartDoublingApi.Scale>`，读取一层历史 Applied `AelisScaledPattern` 包装。
`original()` 返回原始 `IPatternDetails` 引用，`multiplier()` 返回相对于该原始样板的正 `long` 倍率。
查询复用既有缩放解析器，关闭 AELIS 时仍可读取。
null、其他样板和外部管理的样板返回 empty。无法读取的 Applied 包装抛出
`IllegalStateException`，加载方应保留任务与材料并暂停恢复。
加载旧任务时，由调用方逐层处理嵌套，将 `BigInteger` 任务次数乘以各层倍率。
原生第三方包装保留自身的管理权与身份。

### API 调用中的来源标识与循环元数据

总开关开启时，通过 API 成功规划的普通和循环计划都会保留 `AELIS` 来源标识。关闭时直接回退，不标记或修改原生计划。

终端订单超过 `Long.MAX_VALUE` 时，将 AE2 合成计算的根节点和当前尝试的 `long` 数量传给 `tryExecute`。匹配原始请求的调用使用终端输入的完整 `BigInteger`，成功计划保留精确产量、材料数量和字节估算。回退到原生规划与 AE2 发起的缩量尝试使用宿主为当次尝试传入的数量。

目标物同时作为循环启动种子时，求解器只从 AE2 忽略的目标物旧库存中借用已证明缺少的启动量。借用量计入计划的真实输入，并在新增订单之外归还，`PRESERVE_MINIMUM` 和 `MAX_THROUGHPUT` 两种策略均适用。普通配方仍忽略目标物旧库存。分支被拒绝或整次尝试失败时，会恢复借用库存及提取记账。缺少真实种子或其他材料时仍不可提交。

总开关开启时，公共 API 可生成循环计划、保留种子并提交到支持的 CPU。需要恢复 AE2 递归过滤隐藏的候选时，建议调用带 `ICraftingService` 的重载。

```java
var planner = AelisCraftingPlanner.createConfigured(
        AelisCraftingPlanner.NO_PAUSE,
        AelisCraftingPlanner.ProgressListener.NONE,
        grid.getCraftingService());
```

`tryExecute(...)` 返回 `applied() == true` 后，原生 `CraftingSimulationState.buildCraftingPlan(...)` 已自动附带 AELIS 来源标识和已有循环信息。如果接入方自行构造 `ICraftingPlan`，包括普通计划，使用公共接口附加元数据。

```java
ICraftingPlan plan = buildCustomPlan();
plan = AelisCycleExecutionApi.attachToPlan(inventory, plan);
```

`attachToPlan` 要求模拟状态非 null。循环或大整数状态所需的集成接口缺失时，
它会原样返回计划。只在规划成功后调用。选择执行路径前，用 `getPlan` 和
`AelisExactCraftingPlanApi.read` 检查返回计划中有哪些元数据。

重新包装计划但未改变循环样板和执行次数时，复制元数据。

```java
ICraftingPlan replacement = buildReplacementPlan(plan);
replacement = AelisCycleExecutionApi.copyMetadata(plan, replacement);
```

提交时请使用接口返回的计划。AELIS 开启时，接口可能会包装自定义计划。这些接口会保留循环执行顺序、种子策略、精确的材料、任务和产量，以及规划来源。目标计划保留原生记账字段。需要扩展执行时，请使用精确数据和调整后的任务。如果循环样板带有数量包装，接口会还原原始样板并把倍率乘回执行次数。普通样板的包装保持不变。改变循环结构或次数后需要重新规划。以上调用不隐式获取手动库存锁，也不能覆盖总开关。

## 2. 循环感知 CPU 执行

通过 AE2 合成服务提交带有 AELIS 来源标识的计划。服务先使用完整计划选定 CPU，
再判断执行归属，显式指定 CPU 与自动选择共用这个提交点。

从 `1.2.0` 起，自主管理任务与材料账本的 CPU 或执行逻辑实现 `AelisCpuExecutionOwner`，
通过 `aelis$ownsExecution()` 声明归属。`AelisCpuExecutionApi.ownsExecution(ICraftingCPU)`
查询 CPU 本体及原版集群的执行逻辑，空闲时也可查询。归属在当前 CPU 接单、执行与读档后
保持一致。CPU 仍须检查计划要求、容量、权限与循环执行能力，拒收通过正常提交结果返回。

声明自主执行的 CPU 直接收到真实计划、原请求方和操作来源，并继续管理自己的任务、
库存与调度预算。原版 CPU 沿用原生接入。需要托管的 CPU 接收占位订单，实际材料和进度
由托管 worker 持有。旧存档里的托管订单继续恢复到原 worker，直到订单结束。
独立 CPU 通过 `AelisBatchExecutionContext` 共用循环保护与接单事务。

自定义循环执行器还需实现 `AelisCycleAwareCpu`，并按下面的方式为每个循环计划创建控制器。

```java
var cyclePlan = AelisCycleExecutionApi.getPlan(plan).orElse(null);
if (cyclePlan != null) {
    var runtime = AelisCycleRuntimeController.withCyclePhase(cyclePlan);
}
```

`AelisCycleExecutionPlan.seedPolicy()` 决定跨订单策略。`PRESERVE_MINIMUM` 会在压缩步骤执行完后继续保护 `minimumSeeds()`。`MAX_THROUGHPUT` 不保留订单结束后的种子下限。启用阶段执行时，两种策略均须等待已跟踪的循环产物结算。

原版 AE2 CPU 每轮循环派工只开放一个可执行样板，并给出本轮允许的次数。批量执行器只要遵守该次数，从本轮提供的 CPU 库存按样板扣料，登记原版待回料，并在接单成功后扣减任务，就能保留自己的加速。不要跨轮缓存任务或库存。CPU 按实际扣减推进，已由提供器 API 登记的次数不会再算一次。替代材料的成本不足以证明批量安全时，只开放经种子保护提取的一份配方原料。普通订单不变。完全使用私有任务或回料账本的执行器仍需显式接入。

循环控制器仍在保护种子时，请按以下步骤操作。

- 只运行 `currentStep()` 对应的循环样板。
- 普通或循环任务派发前调用 `canDispatch(patternDefinition, possibleInputKeys)`。
- 对当前循环步骤，按实际接收次数调用 `patternDispatched(patternDefinition, crafts)`。普通前置任务和循环计划结束后的任务不调用。
- 实际回料结算后调用 `recordReturned(key, settledAmount)`。模拟插入不调用。沿用 AE2 执行方式的 CPU 应使用待回料数量的实际减少量。独立订单的最终产物可能转存 ME，即使链接接收量为零。
- 使用 `requiredRetainedAmount(key)` 或 `maximumConsumableAmount(key, currentlyStored)`，避免普通任务把库存消耗到当前种子下限以下。
- 最终产物交给请求方前调用 `amountToRetain(key, incoming, currentlyStored)`。
- 将 `snapshot()` 与执行计划一起持久化，并通过 `withCyclePhase(plan, state)` 恢复。

通过 `getPlan`、`attachToPlan` 或 `copyMetadata` 获取的完整计划会补充 `phase()`，包含循环的普通前置和各循环样板的真实产物。使用 `withCyclePhase` 显式启用后，`canDispatch` 会在循环阶段阻止无关普通任务，但放行必要前置。`isComplete()` 仍只表示循环步骤已派发完。`isCyclePhaseComplete()` 还要求跟踪的产物全部返回。即使请求数量已经交付，也须等循环阶段完成后再清理订单，避免丢失最后的补种步骤。自行持久化时要保存 `phase()` 和状态中的 `exactPendingOutputs()`、`exactRemainingCrafts()`，避免饱和投影丢失数量，并通过 `withCyclePhase(plan, state)` 恢复。

旧的 `new AelisCycleRuntimeController(plan)` 和 `(plan, state)` 构造器保留旧的并发执行语义，不启用阶段等待，因此尚未接入 `recordReturned` 的第三方 CPU 不会因升级而卡住。升级 CPU 接入时应同时改用 `withCyclePhase`、结算返回产物并延后完成清理。旧的计划与状态构造器继续可用。

`getPlan(ICraftingPlan)` 返回 `Optional<AelisCycleExecutionPlan>`，在任务图足够完整时补充缺失的阶段信息。请使用返回的循环计划。本次调用推导出的阶段信息会放在返回值中。无法恢复必需样板时，`phase()` 可能仍为 null，保留旧调度行为。控制器工厂不能凭空补齐缺失样板。

| 公共循环类型 | 数据与约束 |
|---|---|
| `AelisCycleExecutionPlan` | 完整构造参数为 `List<Step> steps`、`Map<AEKey, Long> minimumSeeds`、`Set<AEKey> protectedKeys`、`AelisCycleSeedPolicy seedPolicy`、可为空的 `Phase phase`。步骤不能为空，数量必须为正，集合会复制 |
| `Step` | `AEKey patternDefinition`、正数 `long crafts`、`Map<AEKey, Long> inputsPerCraft`、`Set<AEKey> selfReplenishingInputs`、正数 `BigInteger exactCrafts`。`crafts` 为 `min(exactCrafts, Long.MAX_VALUE)`。原有四参数 long 构造器与四参数 BigInteger 重载并存。每个输入属于 `protectedKeys`，自补充键属于该步骤输入 |
| `Phase` | `Set<AEKey> prerequisitePatterns`、`Map<AEKey, Map<AEKey, Long>> outputsPerPattern`。记录每次执行的产量。非 null 阶段必须为每个计划内样板定义提供产物映射条目 |
| `AelisCycleRuntimeController.State` | `int stepIndex`、`long remainingCrafts`、`Map<AEKey, Long> pendingOutputs`、`BigInteger exactRemainingCrafts`、`Map<AEKey, BigInteger> exactPendingOutputs`。long 次数与映射数量是对应精确字段的饱和兼容投影，必须与精确值匹配。`State(int, long)` 生成空待返还表。步骤全部派发完时，`stepIndex == steps.size()` 且 `exactRemainingCrafts().signum() == 0` |
| `AelisCycleAwareCpu` | 默认 `supportsAelisCycleExecution()` 返回 true。`AelisCycleExecutionApi.supports(ICraftingCPU)` 只检查能力声明，不安装执行钩子 |

计划的三参数构造器保留 `MAX_THROUGHPUT`。四参数构造器接收显式策略，初始无阶段信息。`State` 保留 `State(int, long)` 和 `State(int, long, Map<AEKey, Long>)`。精确恢复使用 `State(int, BigInteger, Map<AEKey, BigInteger>)`。`patternDefinitions()` 返回循环样板定义。`runtime.plan()`、`isCyclePattern(AEKey)`、`currentStep()`、`remainingCrafts()`、`exactRemainingCrafts()` 用于检查调度状态。`canDispatch` 本身不会提取或验证库存。

`withCyclePhase(plan, state)` 会用已派发工作校验 `state.exactPendingOutputs()`。已经完成的步骤计入完整的 `step.exactCrafts()`，当前步骤只计入 `step.exactCrafts().subtract(state.exactRemainingCrafts())`，未来步骤不计入。每个待返还键都必须能由这些产物解释，数量为正且不能超过其精确产量总和。`phase()` 为 null 时待返还表必须为空。旧构造器会丢弃阶段信息和待回料条目。加载启用了阶段执行的存档订单时，请用 `withCyclePhase(plan, state)`。

返回产物应随时计入 CPU 可用库存，最终产物用 `amountToRetain` 保留后续循环需要的部分。批量取当前全部输入能支持的次数、`remainingCrafts()` 和提供器安全上限的最小值。`remainingCrafts()` 用作有界的 long 派发窗口，总剩余次数与待返还产物使用 BigInteger 记账。单次派发的材料数量和现有 long 保留量辅助方法仍受 long 范围限制。每次用实际派发次数推进，不固定为初始种子批量，也不追加未规划工作。

在原版 AE2 CPU 上，AELIS 在每 tick 的派工调用处限制可执行的任务，覆盖不调用 `executeCrafting` 的批处理器。AELIS 先按该任务实际扣减的接单次数推进循环，再结算该批回料。

规划器按循环派发顺序计算启动种子量，并将下游配方消耗的库存计入订单的 ME 取料量。使用 `PRESERVE_MINIMUM` 时，计划会满足完整的下单产物并保留最小启动种子量。CPU 应按请求量交付产物，并将预留的种子留在内部库存，待订单结束后由正常清理流程回存 ME。

AE2 裁掉递归分支时，规划器也会恢复为该分支提供消耗品的普通配方。先用已有库存，再为差额安排上游合成。缺少启动种子或上游原料时，计划会列出相应缺口。

如果 Provider 能在 `pushPattern` 调用期间回料，CPU 必须在调用前登记预计收到的物品。延迟返回的产物沿用同一笔登记。若 Provider 拒收，只撤销本次投料对应的待收数量，保留此前已接单任务的回料记录。

不能只实现标记接口。忽略执行顺序、受保护输入、最终产物暂存或状态持久化的 CPU 仍可能卡死。

内置原版与量子 CPU 接入支持 Data Energistics 已标记订单包裹的无实体输出结算，适用于自动规划和直接 API 下单。量子 CPU 只为成功派发后实际登记的包裹产量创建完成记录，原版 CPU 会校正 DE 原有记录的批量计数。虚拟包裹结算后仍须满足循环阶段结束条件。手动取消不受该等待条件影响。独立 CPU 若自行实现虚拟产物，应沿用 DE 的语义，不能用实体包裹或请求方实际接收量代替完成记录。

### 公共 CPU 接入辅助方法

独立 CPU 可以用 `AelisCycleExecutionApi` 准备计划、在循环保护下取料，以及保存和恢复运行状态。无需导入 `runtime` 中的内部实现。

| 方法 | 约定 |
|---|---|
| `ICraftingPlan preparePlan(ICraftingPlan plan)` | 返回应提交的计划，规范化循环数量包装并保留、准备元数据。必须使用返回值 |
| `AelisCycleRuntimeController getRuntime(ICraftingCPU cpu)` | 1.2.0 新增，返回当前订单的实时控制器或 null，覆盖原生读档恢复。第三方 CPU 可实现 `AelisCycleRuntimeAccess` |
| `DispatchScope openDispatchScope(Supplier<AelisCycleRuntimeController> runtime)` | 1.2.0 新增，在本线程的一轮调度中绑定动态查询。Supplier 本身须非 null，可返回 null 表示普通订单。嵌套作用域按逆序关闭并恢复外层 |
| `AelisCycleRuntimeController currentRuntime()` | 1.2.0 新增，读取当前调度作用域的控制器 |
| `List<ICraftingProvider> getUnwrappedProviders(CraftingService service, IPatternDetails pattern)` | 1.2.0 新增，临时暂停 AELIS provider 包装并返回保留提供器身份的快照，结束后恢复外层作用域。投料仍通过共享事务保护 |
| `Map<AEKey, Long> getCyclicCraftAmounts(ICraftingPlan plan)` | 只读的计划循环产量。无数据时为空。请与运行时的待回料分开记录 |
| `ICraftingInventory guardInputs(AelisCycleRuntimeController runtime, AEKey patternDefinition, ICraftingInventory inventory)` | 允许 runtime 为 null，此时返回原库存。返回 null 表示禁止派发。整次提取、追加批量输入和回滚均须使用返回的库存 |
| `long dispatchedCrafts(AelisCycleRuntimeController runtime, AEKey patternDefinition, KeyCounter[] inputs)` | 当前循环步骤的聚合输入实际代表多少次执行，非当前步骤返回 `0`。数组与输入容器不能为 null，各受保护输入必须对应相同的完整正数次数，且不超过步骤剩余量 |
| `CompoundTag writeRuntime(AelisCycleRuntimeController runtime, HolderLookup.Provider registries)` | 序列化非 null 控制器的计划、阶段和待返还状态 |
| `Optional<AelisCycleRuntimeController> readRuntime(CompoundTag tag, HolderLookup.Provider registries)` | 恢复支持的运行时格式，包括旧 v1。空值表示状态缺失、无效或版本不支持。原本保存了循环元数据的订单不能静默当普通订单继续运行 |

`getRuntime` 返回与 CPU 存档和回料共用的对象，应在 CPU 所属线程使用，并在换单后重新查询。
原生执行逻辑已实现 `AelisCycleRuntimeAccess`。采用其他执行逻辑的 CPU 在本体实现该接口，
将查询委托给自己的当前订单。
`getUnwrappedProviders` 的服务参数是 AE2 的 `CraftingService`，其中提供了 `getProviders`。
它保留其他模组的 provider 查询语义。

应在构造 CPU 任务表之前调用 `preparePlan`。仅调用 `getPlan` 不会替换该任务表。受保护库存只属于本次提取尝试，不能跨样板或跨运行时推进缓存复用。`dispatchedCrafts` 本身不推进控制器。没有受保护输入的步骤是合法的，但该辅助方法无法推导其实际执行次数。宿主必须自己确定次数，将其限制在 `remainingCrafts()` 内，再调用 `patternDispatched`。

```java
plan = AelisCycleExecutionApi.preparePlan(plan);
var runtime = AelisCycleExecutionApi.getPlan(plan)
        .map(AelisCycleRuntimeController::withCyclePhase)
        .orElse(null);

// 仅在 CPU 仍拥有对应订单时保存。
if (runtime != null) {
    jobTag.put("cycleRuntime",
            AelisCycleExecutionApi.writeRuntime(runtime, registries));
}

// 标签存在却无效时，必须进入接入方的安全订单处理流程。
if (jobTag.contains("cycleRuntime")) {
    var restored = AelisCycleExecutionApi.readRuntime(
            jobTag.getCompound("cycleRuntime"), registries);
    if (restored.isEmpty()) {
        rejectOrCancelSavedJobSafely(); // 接入方实现，保留或安全返还库存。
        return;
    }
    runtime = restored.get();
}
```

每次插入前保留该订单待返回库存的引用，因为宿主插入代码可能直接结束订单。真实插入后，将 `max(0, min(offeredAmount, waitingBefore - waitingAfter))` 交给 `recordReturned`，不要登记模拟插入或重复登记同一返回量。这些辅助方法不自动安装 CPU 回调、提交订单或实现第三方虚拟产物结算。

### 共享投料事务

如果你的 CPU 自行调度，且提供器能一次接收同一固定输入样板的多份配方，可在 CPU 的调度线程调用 `AelisCpuBatchExecutor.tryDispatch(...)`。它尝试一次派发至少两份可独立执行的配方。调用结束前，同一 CPU 不要开始其他派发，包括提供器回调触发的派发。

1. 传入订单的循环控制器（普通订单传 `null`）、样板、CPU 当前实际使用的库存和待回料计数器、所在世界以及能量来源。将剩余任务数、CPU 本 tick 的预算和提供器容量中的最小值作为 `maximumCrafts`。
2. 提供 `Delivery.push(pattern, inputs, crafts, own)` 回调。回调会收到本批次数和各输入槽的用料总量。提供器必须整批接收或整批拒绝。提供器一旦接管材料，立即调用 `own.run()`，再做后续清理。
3. 在 `Accounting.accepted(crafts, outputs, remainders)` 中按已接收的次数扣减任务，处理待回料计数的变化并保存 CPU 状态。执行器会在调用提供器**之前**登记预期收到的产物和退回的容器，所以当场回料也能结算。不要重复登记这些数量，也不要再次推进循环。转交材料后即使投料回调抛出异常，记账回调仍会执行。处理异常时不要重发已接收的任务。
4. 返回 `0` 表示没有派出任务，可以尝试原有的受保护单次派发。返回正数表示一次投料成功接收的配方份数。实际回料、为后续循环留存最终产物、存档和虚拟产物结算仍由 CPU 处理。

执行器要求每个输入槽只有一个候选材料，且该材料有效，数量和倍率都为正数。批量受当前库存、循环步骤、能量及 `long` 待回料计数器的剩余空间限制。计数器必须同时容纳产物和退回的容器。本批用料不能依赖尚未返回的产物。提供器拒收时，执行器会撤销本次尚未结算的待回料登记，并通过同一个库存视图退回材料。

如果你已经通过 `ICraftingService.submitJob` 提交订单，继续使用这个入口即可。它识别带 AELIS 来源标识的计划，包括直接使用规划 API 成功生成的计划。原生 CPU 使用自己的库存和任务记录。对于符合条件且需要托管的订单，服务可以在独立调度器上提交一笔标准请求方订单，等待一个唯一的发射物，用于占住所选 CPU 和原订单所需的字节容量。占位订单没有配方或原料，实际材料、任务、请求方链接和待回料均由托管执行器持有。选中的 CPU 必须能接收标准请求方订单并公布活动任务。没有可用容量时，提交失败。需要超出原生 `long` 记账范围的订单会跳过这条占位路径，仍需交给支持精确数量的执行器。

符合条件的 NeoECOAE 并行提供器一次接单可以执行多份固定输入配方，即使 CPU 只剩一次操作额度。内置批量投料不会跨越受保护的循环步骤，并且只用手头已有的材料。无法安全批量执行时，会尝试受保护的单次派发。其他规划器生成的订单保持原有行为。

如果提供器采用不同的交付协议，可用 `AelisBatchExecutionContext` 在取料和派发时共用同一套循环保护。独立 CPU 调用 `AelisBatchExecutionContext.acquire(runtime, patternDefinition, source)`。循环订单传入自己的控制器，普通库存访问传 `null`。原生调度钩子可调用 `acquire(patternDefinition, source)` 来取得当前控制器。

1. 如果 `inventory()` 返回 `null`，跳过本次派发。按 `maximumCrafts()` 限制本批次数，并自行核对实际库存、容量和权限。首次取料、追加取料和退款都用返回的库存视图。重新获取视图可能重置循环用料上限。`hasCycleProtection()` 为 true 时，无限输入也要遵守循环保护。
2. 先在 CPU 上登记预期回料，这样提供器在调用期间回料也能结算。交付材料前，用 `beginDispatch(actualInputs, actualCrafts)` 打开事务，校验循环阶段、实际次数和受保护输入。零输入样板可传空数组，并提供已确认的正数次数。运行时、样板和输入数组相同时，嵌套的 `beginProviderDispatch` 会复用外层事务。请传入同一个数组。
3. 提供器接管材料时调用 `accepted()`。通过 API 接单的提供器可在此时调用 `acceptCurrentDispatch()`。接单后的清理即使抛出异常，也要保留已接受状态。无论走哪条路径都要关闭事务。关闭时如果尚未接单，循环记账会回滚。CPU 还需清除本次尚未结算的待回料登记，并用原库存视图退回自己仍持有的有限实物。关闭内层句柄时，由外层事务决定是否回滚。

取料、确认接单、投料期间的回料回调和关闭事务都在同一调度线程完成。每次派发都重新获取事务上下文。每份实际返回的产物都只记账一次，副产物也一样。

### 大整数 CPU 执行

如果你的 CPU 自行执行精确订单，请用 `BigInteger` 记录总工作量和剩余交付量，再通过提供器的 `long` 接口分批派发。选择执行路径前，可用 `AelisExactCraftingPlanApi.executionRequirement(plan)` 查看哪些数量需要精确处理。

1. 用 `AelisExactCraftingPlanApi.getPatternTimes(plan)` 建立任务表。用它完整替换计划里的 `long` 任务表，避免重复计数。用 `getFinalOutputAmount(plan)` 或 `read(plan)` 读取请求的交付量。用 `AelisCycleExecutionApi.getExactCyclicCraftAmounts(plan)` 单独读取循环产量，不把普通任务的产量算进去。这些映射和 `read(plan)` 的快照都是只读的。
2. 每次派发的数量要能用 `long` 表示，并给 CPU 已持有的库存和仍在途的产物留出空间。按提供器实际接收的次数扣减任务。物品和流体副产物都要计入产物账本。无限输入属于虚拟供应，退款时不能当作实物加回库存。
3. 用准确的剩余交付量创建 `AelisExactOutputProgress`。实际交付后，按对方真正接收的数量调用 `delivered(actualAmount)`。模拟插入时不调用。需要 `long` 类型的交付上限时，使用 `window()`。它会将剩余交付量限制在 `Long.MAX_VALUE` 以内。将 `remaining()` 存成十进制字符串，加载时恢复为 `BigInteger`。存档还要保留可在加载时重新解析的样板定义。恢复失败时，安全拒绝或取消订单，保全材料。
4. 如果要显示进度，让 `AelisExactCraftingCpu.aelis$getRemainingOutput()` 返回精确的剩余交付量。没有活动的精确订单时返回 `null`。计算 `aelis$getPendingOutputs()` 时，用各样板未派发的次数乘以单次产量，再按资源种类汇总。已经派发但尚未回收的产物通过在途账本提供给 `aelis$getActiveOutputs()`。宿主如果沿用原生状态显示，可让这些可选映射保留默认空值。这个状态接口不会提供接单或执行能力。

如果你在编写规划器，可调用 `AelisExactCraftingPlanApi.attachExecutionMetadata(plan, output, tasks, infiniteInputs)`，并使用返回的计划。传入正数的精确产量、包装或倍增后实际要执行的完整任务表，以及精确的无限输入数量。产量为 `null` 或非正数、传入 `null` 映射，或条目中的键或数量为 `null`、数量非正时，接口原样返回计划。空任务映射会保留原生任务。没有非空的精确任务映射时，`getPatternTimes` 使用原生样板次数。应用倍率前，先查询原生智能倍增信息。替换成工作量等价的计划时，使用 `AelisCycleExecutionApi.copyMetadata(source, target)` 返回的计划。[原生智能倍增](#原生智能倍增)

## 3. 无限存储标记

### 物品标签

普通物品型存储元件优先使用下面的公共标签。

```text
#appliedenhancements:infinite_storage_cells
```

在接入模组中创建下面这个文件。

```text
src/main/resources/data/appliedenhancements/tags/item/infinite_storage_cells.json
```

例如，在文件里标记物品元件和流体元件。

```json
{
  "replace": false,
  "values": [
    "examplemod:infinite_item_cell",
    "examplemod:infinite_fluid_cell"
  ]
}
```

在 Java 中，可以获取标签标识或查询物品是否带有该标签。

```java
TagKey<Item> tag = InfiniteStorageCells.ITEM_TAG;
boolean marked = InfiniteStorageCells.isMarked(stack);
```

`isMarked` 对 null 或空物品返回 false。运行时标记接口没有方法，必须由存储库存本身实现。只在磁盘物品类型上实现不会标记已挂载库存。

KubeJS 也可以写入该物品标签。

```javascript
ServerEvents.tags('item', event => {
  event.add('appliedenhancements:infinite_storage_cells', [
    'examplemod:infinite_item_cell'
  ])
})
```

### 运行时标记

特殊的 AE2 `StorageCell` 如果找不到稳定对应的物品，可以同时实现下面的标记接口。

```java
public final class ExampleInfiniteInventory
        implements StorageCell, InfiniteStorageCellMarker {
    // StorageCell 实现省略。
}
```

同时开启总开关和 `storage.infinite.enable_listing_limit_bypass` 后，标记使元件允许取出的物品成为无限供应，规划也按无限材料处理。取出前通过当前挂载包装器模拟检查物品和操作来源，实际取出不消耗被标记元件的库存。列表继续使用 `9.2E` 哨兵。单独关闭无限选项会保留元件原有的供应规则。未标记的有限元件不会因为数量很大而被识别为无限。

## 4. 第三方编码样板与样板筛选

### 注册产物解析器

在 Common Setup 的 `enqueueWork` 中注册一次。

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

编写解析器时，请遵守下面的规则。

- 优先级越高越早执行。优先级相同时按注册 ID 排序。
- 同一个 `ResourceLocation` 只能注册一次。
- 返回空列表表示“不处理这个物品”，API 会继续调用下一个解析器。
- 第一个 `AEKey` 是重复分组使用的主产物。
- 返回值不包含数量。重复判断故意忽略最终产量。
- 解析器异常会被记录并跳过，随后继续其他解析器或 AE2 原生解码。

### 直接使用重复与失效检测

```java
List<PatternDuplicateApi.PatternEntry> entries = collectEntries();

Map<PatternSlotRef, AEKey> outputs =
        PatternDuplicateApi.indexPrimaryOutputs(entries, level);

Set<PatternSlotRef> duplicateSlots =
        PatternDuplicateApi.findDuplicateSlots(outputs);

Set<PatternSlotRef> invalidSlots =
        PatternDuplicateApi.findInvalidSlots(entries, level);
```

也可以使用任意稳定键调用泛型重载。

```java
Set<PatternSlotRef> duplicates =
        PatternDuplicateApi.findDuplicateSlots(customSlotToKeyMap);
```

`PatternSlotRef.containerId()` 使用 AE2 为机器容器分配的服务端 ID。菜单槽位索引不能用在这里。该引用只应在当前终端保持打开期间使用。

其构造器为 `PatternSlotRef(long containerId, int slot)`，要求 `slot` 非负。构造记录本身不保证容器或槽位存在，也不代表玩家有访问权限。

`PatternDuplicateApi.isInvalidPattern(...)` 用于判断 AE2 与已注册第三方产物解析器均无法解析的编码样板。`findInvalidSlots(...)` 可批量返回这些样板所在的槽位。

直接查询方法包括 `resolveOutputs(ItemStack, Level)`、`primaryOutput(ItemStack, Level)`、`isInvalidPattern(ItemStack, Level)`、`outputMatchesSearch(ItemStack, Level, String)`。`registeredOutputResolvers()` 返回注册快照。`findDuplicateSlots` 接收 `(Collection<PatternEntry>, Level)` 或 `Map<PatternSlotRef, K>`。`findInvalidSlots`、`indexPrimaryOutputs` 接收 `(Collection<PatternEntry>, Level)`。`PatternEntry(PatternSlotRef, ItemStack)` 保留传入物品引用，需要长期快照时应自行复制可变的 `ItemStack`。null、空物品或 null 世界不会解析出产物。普通非样板物品不会自动判为失效。`outputMatchesSearch(...)` 按所有产物的本地化显示名匹配搜索词，并使用 `Locale.ROOT` 转为小写。

## 5. 兼容样板终端注册

在 Client Setup 中注册精确的客户端界面类名。

```java
event.enqueueWork(() -> PatternTerminalIntegrationApi.register(
        ResourceLocation.fromNamespaceAndPath("examplemod", "pattern_terminal"),
        PatternTerminalIntegrationApi.Family.AE2_PATTERN_ACCESS,
        "examplemod.client.gui.ExamplePatternAccessScreen"));
```

请选择与界面布局匹配的类型。

| `Family` | 约束 |
|---|---|
| `AE2_PATTERN_ACCESS` | 必须继承 AE2 样板管理终端并保留其槽位行与机器标题布局 |
| `EXTENDEDAE_PATTERN_ACCESS` | 必须继承 ExtendedAE 扩展样板终端并保留其对应布局 |

注册成功的兼容终端会获得重复筛选、失效样板筛选、快速移动、框选、右键菜单和机器组剪切/粘贴控件。“重复”“失效”和“移动”三种模式互斥。

AE2 系列界面会继承内置样板管理终端的独立第二行工具栏，避免遮挡本地化标题与搜索框。ExtendedAE 系列界面保留原有顶部控件布局。

下列终端已有内置注册。

- AE2 样板管理终端
- AE2WTLib 无线样板管理终端
- ExtendedAE 扩展样板管理终端
- ExtendedAE 无线扩展样板管理终端

完全自定义的行模型不能仅靠注册自动获得功能，应直接使用 `PatternDuplicateApi`、`PatternBatchMoveApi` 和 `PatternQuickMoveSession` 实现自己的界面层。

注册 ID 必须唯一，界面名必须是精确运行时类名。`registrations()` 返回快照。`supports(Object screen, Family)` 与 `supports(String screenClassName, Family)` 查询精确注册。注册父类不会自动注册其全部子类。

## 6. 原子批量移动样板

### 服务端菜单直接实现接口

```java
public final class ExamplePatternMenu extends AbstractContainerMenu
        implements PatternBatchMoveApi.MenuExtension {

    @Override
    public PatternBatchMoveApi.Result movePatterns(
            ServerPlayer player,
            PatternBatchMoveApi.Request request) {
        // 1. 验证玩家仍有权访问当前终端。
        // 2. 重新读取并验证每个来源样板。
        // 3. 验证目标机器、目标槽和容量。
        // 4. 先保存全部快照，再一次性提交。
        // 5. 任意失败都恢复全部来源和目标。
        return PatternBatchMoveApi.Result.success(movedCount);
    }
}
```

### 为不能实现接口的菜单注册处理器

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
                return executeAtomicMove(player, (ExamplePatternMenu) menu, request);
            }
        }));
```

菜单自身的 `MenuExtension` 优先于已注册处理器。处理器优先级越高越早检查，同优先级按 ID 排序。第一个 `supports(menu)` 返回 `true` 的处理器负责请求，其失败不会继续尝试其他处理器。ID 必须唯一，`registeredMenuHandlers()` 返回注册快照。

### 客户端发起请求

```java
PatternBatchMoveApi.requestMove(
        menu.containerId,
        selectedSources,
        targetContainerIds,
        preferredTargetSlot);
```

请求字段需要满足下面的限制。

| 字段 | 含义 |
|---|---|
| `sources` | 来源 `PatternSlotRef`，数量 `1..512` |
| `targetContainerIds` | 候选目标机器容器 ID，数量 `1..128` |
| `preferredTargetSlot` | 首选目标槽。`-1` 表示自动选择 |

客户端数据不可信。服务端处理器必须重新验证菜单 ID、玩家权限、来源内容、目标容量和同源目标，并保证全有或全无。`PatternBatchMoveApi` 会捕获处理器运行时异常并返回 `APPLY_FAILED`，但自定义处理器自己的库存回滚仍由接入方负责。

内置 `PatternAccessTermMenu` 处理器会在规划事务前通过 `PatternDuplicateApi.isInvalidPattern(...)` 跳过失效编码样板。这些样板留在原槽位，其余有效来源仍按事务一次性提交。自定义处理器如需一致行为，也应采用同样策略。

`execute(ServerPlayer, Request)` 在服务端同步返回 `Result`。`Request(int menuId, List<PatternSlotRef> sources, List<Long> targetContainerIds, int preferredTargetSlot)` 复制两份列表，要求菜单 ID 非负、首选槽至少为 `-1`。`copySources(Collection)` 与 `copyTargets(Collection)` 公开相同的非空和数量校验。`Failure` 包括 `NONE`、`INVALID_MENU`、`INVALID_SOURCE`、`INVALID_TARGET`、`SAME_TARGET`、`NOT_ENOUGH_SPACE`、`APPLY_FAILED`。失败结果必须移动零个样板，建议使用 `Result.success(...)` / `Result.failure(...)` 工厂。内置请求载荷会将服务端结果显示为系统消息，`requestMove(...)` 自身返回 void。

## 7. 自定义客户端快速移动会话

`PatternQuickMoveSession` 仅能在客户端代码中引用。每个打开的终端界面创建一个实例。

```java
private final PatternQuickMoveSession quickMove = new PatternQuickMoveSession();

@Override
public void onClose() {
    quickMove.clear();
    super.onClose();
}
```

界面打开后，可按下面的顺序处理输入。

1. `setEnabled(true)` 开启移动模式。
2. 鼠标按下时调用 `beginSelection(...)`。
3. 拖动时调用 `drag(...)`。
4. 松开时调用 `finishSelection(...)`。
5. 绘制阶段调用 `renderSelectionBox(...)` 与 `renderSelectedSlots(...)`。
6. 剪切时调用 `cutSelectedPattern(...)` 或 `cutGroup(...)`。
7. 粘贴时调用 `paste(...)`，由公共网络 API 发往服务端。
8. 关闭界面或切换到互斥模式时调用 `setEnabled(false)` 或 `clear()`。

`PatternQuickMoveSession` 不直接修改服务端库存。界面层仍需正确维护“显示槽位到真实来源槽位”的 `Map<PatternSlotRef, PatternSlotRef>`。

关闭模式会清除选择与剪切缓存。`clear()` 只清除缓存状态，不改变 `enabled()`。退出快速移动模式时使用 `setEnabled(false)`。普通框选替换之前的选择，`beginSelection(..., true)` 从已有选择中减选，普通单击切换一个槽位。超过批量移动限制时不会提交超限请求。

`enabled()`、`selectedCount()`、`cutCount()`、`hasCutBuffer()`、`isSelected(PatternSlot, Map<PatternSlotRef, PatternSlotRef>)` 可查询会话状态。`cutGroup(Collection<PatternContainerRecord>)` 返回缓存数量。`paste(int, List<Long>, int)` 只说明客户端是否发出了请求。是否移动成功要看服务端更新。`finishSelection` 与绘制方法虽然接收 `Collection<Slot>`，实际可选择项仍须为 AE2 `PatternSlot`。鼠标与选择框使用屏幕坐标。槽位覆盖层使用菜单局部坐标，需配合界面的 GUI 平移。

## 8. 网络物品右键菜单扩展

从 `1.0.5` 起，内置物品操作菜单使用独立的“打开物品操作菜单”绑定，默认 **Alt＋右键**。样板快速移动的剪切、粘贴使用“打开样板移动菜单”，默认 **右键**。两项均检查 NeoForge 修饰键和 GUI 状态。旧共享绑定保留给样板移动，因此已保存的右键设置不会覆盖新的物品操作默认值。开启模式下，已注册的兼容界面会自动采用这一区分，注册菜单条目不会修改任何绑定。完全自定义的界面需要自行分开处理两类输入。关闭 AELIS 后，按键绑定仍已注册。此时公共菜单 API 会跳过自定义条目提供器，也不会执行条目的操作。

在 Client Setup 中注册菜单项提供器。

```java
event.enqueueWork(() -> NetworkItemContextMenuApi.register(
        ResourceLocation.fromNamespaceAndPath("examplemod", "inspect_item"),
        100,
        context -> {
            if (!context.key().getId().getNamespace().equals("examplemod")) {
                return List.of();
            }
            return List.of(new NetworkItemContextMenuApi.Entry(
                    Component.literal("复制并检查"),
                    NetworkItemContextMenuApi.Context::copyId));
        }));
```

提供器每次打开菜单时执行，可以根据 `key()`、`storedAmount()`、`requestableAmount()` 与 `craftable()` 决定是否返回条目。优先级高的注册先执行，优先级相同时按注册 ID 排序。重复 ID 会被拒绝，提供器运行时异常会记录后跳过。

`EntryProvider.createEntries(Context)` 返回条目列表，null 列表和条目会被跳过。`Entry(Component label, Consumer<Context> action)` 要求两个参数非 null，`activate(Context)` 执行客户端动作。`registrations()` 返回注册快照，`entries(Context)` 重新构建不可修改的自定义条目列表。Context 只属于当前菜单调用，不应长期保存并当作服务端库存句柄。

`Context` 提供 `extractOne()`、`extractStack()`、`extractAmount(long)`、`requestCraft()`、`copyName()`、`copyId()` 和 `searchSameMod()`。第三方自定义服务端动作仍必须使用自己的网络载荷，并重新验证玩家当前菜单、权限、资源键和数量，不能信任注册在客户端的菜单项。

## 9. Provider 调度批次回调

需要感知 AE2 合成 CPU 调度批次的 Provider，可以在实际 Provider 实例上实现。

```java
public final class ExampleProvider implements MolecularBalancedBatchProvider {
    private KeyCounter[] currentBatch;

    @Override
    public void appliedenhancements$beginBalancedBatch(KeyCounter[] firstInputs) {
        currentBatch = firstInputs;
        // 创建批次队列或事务上下文。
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

开始和结束回调遵守下面的规则。

- 同一次 AE2 CPU 调度中，第一次 `pushPattern` 前调用开始回调。
- 同一 Provider 的后续推送属于同一批次。
- 每次成功开始都会配对一次结束，包括推送或外层调度异常退出。
- `firstInputs` 是第一次尝试输入的防御性快照。
- 开始回调不表示第一次推送一定会被 Provider 接受。

默认的 `appliedenhancements$beginAdaptiveBatch(...)` 会转发到 `appliedenhancements$beginBalancedBatch(...)`，现有实现无需额外覆盖。

内置批次回调作用域目前属于 AE2 原生 CPU。AdvancedAE 量子 CPU 的循环支持不代表同时提供这套独立的批次回调。独立 CPU 若要支持该接口，应明确实现同样的开始/结束配对。Provider 实现接口本身不会提高批量大小或启用智能倍增。实现方应在 `finally` 中清理批次状态，批次结束后如需保留输入快照，应自行复制。

## KubeJS 边界

KubeJS 仅支持通过物品标签标记无限磁盘。下面这些功能没有 KubeJS API。

- AELIS 规划会话
- 编码样板 Java 解析器注册
- 样板终端界面注册
- 网络物品右键菜单项注册
- 原子批量移动处理器
- 提供器调度批次回调

这些能力涉及 AE2 Java 类型、客户端界面或服务端事务验证，应由 Java 模组接入。

## 发布前检查清单

独立 CPU 须验证自己的实际派发、回滚和取消边界。

- [ ] 只从稳定 API 包导入类型。
- [ ] 可选兼容代码已隔离，缺少 Applied Enhancements 时不会触发类加载。
- [ ] 关闭时，新的原生请求由 AE2 规划，显式 AELIS 规划返回回退结果。发起精确计算前先开启 AELIS，并确认服务器会同步后续的设置变更。
- [ ] 客户端 API 只在客户端类和 Client Setup 中使用。
- [ ] 注册 ID 使用接入方自己的命名空间且不会重复。
- [ ] AELIS 实例没有跨计算或跨线程共享。
- [ ] 普通回退时继续自己的规划器或 AE2 原生路径。
- [ ] 自定义计划使用 `attachToPlan` 或 `copyMetadata` 的返回值，保留 AELIS 来源标识与循环元数据。
- [ ] 目标物种子测试验证完整新增产量和借用种子归还，并拒绝真实输入不足的订单。
- [ ] 批量移动处理器在服务端重新验证所有客户端字段。
- [ ] 批量移动失败能恢复所有来源和目标槽。
- [ ] `PatternQuickMoveSession` 在关闭界面时清除。
- [ ] 网络物品菜单的自定义服务端动作重新验证所有客户端字段。
- [ ] 已在 AE2 `19.2.17` 和目标整合包中完成客户端与服务端验证。
