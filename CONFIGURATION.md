# Configuration / 配置参考

Minecraft 1.21.1 / NeoForge.

Applied Enhancements **1.1.9** uses `config/appliedenhancements-common.toml`
in each instance.
API integration: [English](docs/API_INTEGRATION.md) · [中文](docs/API_INTEGRATION_ZH.md)

## Startup mode

**AE2 stays native by default.** The existing `crafting.aelis.enable_automatic_planner`
key is the master switch for patches to **native AE2 behavior**, not just planner
selection. Standalone enhanced devices are independent. To opt in to the patches,
edit the existing section on **both client and server**:

```toml
[crafting.aelis]
enable_automatic_planner = true
```

The mode is chosen before classes are patched and is fixed until process exit.
Unless the startup configuration enables integration, AE2 stays native. Use the
same value on both sides and fully restart both; reloading the config, reopening
a world or reconnecting cannot change the running mode. An enabled peer requires
the mod's protocol `12` payloads; an off peer registers none. NeoForge rejects
mixed modes rather than letting the two sides use different AE2 status codecs.

**Before switching off, finish or cancel active AELIS crafting jobs while the
integration is still enabled.** The switch does not migrate live jobs or rewrite
CPU save data into native AE2 jobs.

## Options

Except for the master switch, the effects below apply **only when it is on**.
A default of `true` for a cache or screen is not an exception.

| Path | Default | Behavior / range |
| --- | --- | --- |
| `crafting.max_crafting_order_amount` | DISABLED | Host input, long input or BigInteger input; submitted requests keep the host planning flow |
| `crafting.enable_progress_display` | false | Calculation progress and planner-path display |
| `crafting.enable_enhanced_material_calculation` | false | Enhanced preview stock/crafting/missing statistics |
| `crafting.aelis.enable_automatic_planner` | false | Startup master for patches to native AE2, including explicit API actions; both sides must match |
| `crafting.aelis.enable_plan_screen` | true | Local client AELIS plan-review screen; false keeps AE2's original confirmation screen without changing planning or execution |
| `crafting.aelis.enable_big_integer_planning` | true | Arithmetic preference for automatic AELIS; with the master on, explicit exact service requests remain exact even if this preference is false |
| `crafting.aelis.max_nodes` | 100000 | 1000–1,000,000 nodes per attempt |
| `crafting.aelis.compile_budget_ms` | 2000 | 100–30000 ms per compile attempt |
| `crafting.aelis.enable_diagnostics` | false | Compatibility setting for older OmniSequence builds; this release emits no planning traces |
| `crafting.aelis.cycle_solver.max_scc_nodes` | 256 | 4–1024 material nodes per cyclic component |
| `crafting.aelis.cycle_solver.max_search_states` | 1000000 | 1000–10,000,000 branch-search states |
| `crafting.aelis.cycle_solver.budget_ms` | 1000 | 10–5000 ms per cyclic solve |
| `crafting.aelis.cycle_solver.seed_policy` | PRESERVE_MINIMUM | Preserve proven starter seed; MAX_THROUGHPUT uses available cycle stock |
| `performance.pattern_cache.enabled` | true | Pattern-input and container-return caching |
| `performance.pattern_cache.max_entries_per_pattern` | 32 | 8–256 retained entries per pattern |
| `performance.storage_bus.enable_slot_index` | true | Candidate-slot index for item storage buses |
| `performance.io_bus.enable_slot_routing` | true | Validated import/export routing hints |
| `storage.infinite.enable_listing_limit_bypass` | false | Explicitly marked infinite cells supply without finite listing limits |

These options and their sections, tooltips and enum choices have English and Simplified Chinese translations.
With the master on, Configured 2.6.3 also uses the localized enum labels and
translated tooltips. Generated TOML comments include both languages, numeric
ranges and allowed values. Keep the stored identifiers below when editing TOML.

| Stored value | English label | 中文显示 |
| --- | --- | --- |
| `DISABLED` | Native AE2 | AE2 原生处理 |
| `LONG_MAX` | Up to 64-bit Integer Limit | 64 位整数上限 |
| `BIG_INTEGER` | Arbitrary-Precision Quantities | 任意精度数量 |
| `PRESERVE_MINIMUM` | Preserve Minimum Seeds | 保留最低种子 |
| `MAX_THROUGHPUT` | Maximum Throughput | 最大吞吐量 |

## What the master switch covers

When off, this mod applies **none** of the common or client Mixins in its
[manifest](src/main/resources/appliedenhancements.mixins.json), including field
accessors, invokers and marker interfaces. Its setup, event, networking, JEI and
public API paths cannot activate the following effects separately. Other mods
retain their own behavior; this switch controls Applied Enhancements only.

| Area | Changes made only in enabled mode |
| --- | --- |
| Planning and confirmation | Intercept calculation attempts and tree requests; solve cycles, track exact requests, missing materials, crafts and bytes across simulation states, and attach metadata to plans and summaries. Open AELIS confirmations can reserve finite stock against new plans and extraction; waiting-input submission is available from the plan screen. |
| CPU execution, progress and saves | Add cycle capability to supported CPUs; limit task and input batches, retain seeds, settle returned outputs, and defer successful completion until the cycle finishes. Provider lookup, paired batch callbacks and ordered sparse processing-pattern pushes affect dispatch and refunds. Job and elapsed-work counters feed progress; CPU NBT can store the full task list, inventory and AELIS cycle state for recovery. Off, AE2 alone handles its jobs and saves. |
| Pattern caches | Cache encoded input validation and container-return keys under `performance.pattern_cache`. Separately, mark the network provider's sorted pattern list clean after sorting; that fix also requires the master. |
| Storage, I/O and infinite supply | Index candidate slots on the storage bus; reuse validated import/export routing hints and import facades, and skip exhausted or zero-amount probes. Track mounted cells and wrappers; the infinite option can change permitted extraction, listings and crafting simulations for explicitly marked sources. A tag or large count alone does not change native AE2. |
| Terminals, menus, widgets and rendering | Extend the amount field and confirmation menu; add the plan screen, graph, progress/CPU labels and tooltips, status sorting and exact amount rendering. Pattern terminals gain filters, source tooltips, group/slot controls, box selection and atomic Cut/Paste. GUI bindings and input/render events drive Quick Move and ME item actions, including server-validated extraction. The infinite option also changes compact amounts and cell tooltip previews. |
| Packets and codecs | Register mod payloads for login/reload settings, calculation progress/path and material totals, exact quantities, graph requests/replies, waiting-input start, pattern moves and item extraction. Separately, extend AE2's own `CraftingStatus` read/write format with exact entry counts and batch data. **Off: no mod channels, sends or handlers, and no extra bytes in AE2 traffic.** |
| Optional mods | AdvancedAE quantum CPU execution and saves; Data Energistics virtual order completion; Useless/ExtendedAE Plus smart-doubling compatibility and Omni/Molecular batch adapters; AE2 Crafting Tree totals and widget labels; ExtendedAE and AE2WTLib terminal controls and wireless amount handling; JEI item actions/bookmarks; Configured nested saves and translated enum labels/tooltips. None of these hooks is installed by Applied Enhancements when off. |
| Public API | Explicit AELIS and legacy MaxFast requests cannot opt native AE2 into planning, plan rewrites or CPU execution. Addon registrations cannot activate terminal or inventory actions. Public Java types, pure value/metadata helpers, config, translations and the infinite-cell tag still exist. See the [API's disabled-mode contracts](docs/API_INTEGRATION.md#startup-mode-and-api-calls). |

## Enhanced ME devices

These options affect the standalone pink devices only, with or without AELIS.
Edit `config/appliedenhancements-common.toml` on the server (or the host instance in single-player), then restart:

```toml
[enhanced_me]
interface_slot_limit = 9223372036854775807
import_bus_transfer_limit = 9223372036854775807
export_bus_transfer_limit = 9223372036854775807
```

Each value is an integer from `1` to `9223372036854775807`, in native units (items or millibuckets for item and fluid storage). The interface limit applies **per slot** to storage and stock targets. The bus limits apply **per work cycle**, not per filter. The actual transfer still depends on the available inventory, capacity and AE2 network state. A long-capable AE2 local inventory can move a long amount in one operation; standard NeoForge item/fluid handlers still use `int` and ordinary chests have their normal stack and slot limits.
Lowering the interface limit does not delete existing stock. Slots above the new limit can still be drained, but cannot accept more until they are below the limit.

## Planning and reservations

With the master on, the AELIS plan screen defaults on. To disable just the screen, set
`enable_plan_screen = false` in the existing `[crafting.aelis]` section on the
client. Once the changed configuration is loaded, an open AELIS plan screen also
returns to the original AE2 view. This is a local presentation preference, not a
server-controlled planner or crafting switch. With the screen enabled, the custom
view shows a waiting state when confirmation opens and while replanning. AELIS
results stay there; native AE2 and external results switch to AE2's original view
without added planner labels. Detailed AELIS phases and measured progress follow
`crafting.enable_progress_display`; the custom view's waiting animation also
works when that setting is disabled.

Materials and Craft Tree are views of the same plan. The graph loads on demand;
node sizes follow their text, and only cyclic amounts add a cyclic-quantity row.
Instructions wrap below the graph or appear in the Graph Help tooltip on compact
layouts. The 512-node, 2048-edge graph limit is fixed and has no separate setting;
use Materials for the complete summary when the graph is limited. Layout and
node-position changes do not change recipes or execution.

With the master on, `DISABLED` leaves host quantity input unchanged,
`LONG_MAX` extends it to signed 64-bit quantities, and
`BIG_INTEGER` permits arbitrary-precision input. Submission calls the host's
`confirm` and `planJob` methods, preserving its requester and returned Future.
The quantity mode does not enable AELIS or choose an external planner. Replanning
and Back preserve the submitted quantity through the same host methods.
The standard crafting-service boundary accepts long; a BigInteger submission is
exact when handled by AELIS, while other planners retain their own numeric limits.
An exact plan alone does not give an arbitrary CPU exact execution capability.
Long fields are compatibility projections, not proof of exact physical supply.

Manual confirmation reservations apply to AELIS results in enabled mode.
Finite stock reserved by other open AELIS confirmations is excluded from new
plans and extraction. Current explicitly infinite sources are excluded from finite locks;
marking is determined by the current cell and access, not by a Long.MAX_VALUE count.

## Native arithmetic and remaining checks

In enabled mode, Applied Enhancements does not reject native AE2 plans for
64-bit arithmetic overflow. Exact task accounting and saturated progress
projections remain. Thread/side checks, real material reservations and dispatch
ownership/capacity contracts still apply. In off mode AE2 uses its own arithmetic.

## Migration and logs

Old split/pre-AELIS options migrate to the current functional sections with backups.
Old numeric order settings migrate to the three-state mode. With the master on,
the Configured compatibility patch preserves unchanged nested settings when saving.

The diagnostics compatibility setting defaults off. Uninstalled optional addons
do not produce missing-class warnings from this mod. Warnings and errors report
the cause in one line. Repeated faults are limited to one message per category per
minute, with separate rolling budgets of eight warnings and four errors per
minute across all machines. Category history is
bounded at 128 entries per severity; excess categories share an overflow window.
Warnings do not consume the error budget. Logging does not alter rejection,
retry, cancellation or material ownership.

## 中文

**默认保留原生 AE2。** `config/appliedenhancements-common.toml` 中已有的
`crafting.aelis.enable_automatic_planner` 是本模组对原版 AE2 行为的补丁总开关，不只是自动规划；独立增强设备不受该开关限制。
要启用，请在客户端和服务端已有的 `[crafting.aelis]` 节中都设置
`enable_automatic_planner = true`，然后完整重启两端。模式在启动时、类变换前确定；
重载配置、重进世界或重连均不切换模式。开启端要求本模组的协议 `12` 载荷，关闭端不注册
任何载荷，因此两端设置不一致时无法连接，不会混用两种 AE2 状态包格式。

**切换为关闭前，先在开启状态下完成或取消所有正在执行的 AELIS 订单。**
总开关不会将运行中的订单迁移为原生任务，也不会为此改写 CPU 存档。

### 总开关涵盖的改动

关闭时，[清单](src/main/resources/appliedenhancements.mixins.json) 中的通用和客户端
Mixin（包括访问器、方法调用桥接和标记接口）一律不应用；事件、载荷、可选联动及显式 API
也不会改变原生 AE2。其他模组自身的功能不受本开关控制。

| 领域 | 仅在总开关开启时生效的增强 |
| --- | --- |
| 规划与确认 | 介入计算尝试及合成树请求，求解循环，在模拟状态、计划与摘要中跟踪精确订单、缺料、合成量和字节数；手动确认预留有限库存，计划界面可提交等待补料订单。 |
| CPU、进度与存档 | 限定循环任务及投料批次，保留种子、结算返回物、延后任务完成；调整供应方调度、批次回调及稀疏加工样板的投料与退款。任务与耗时计数用于显示进度，CPU 保存和恢复完整任务表、库存及 AELIS 循环状态。关闭时仍由 AE2 自己读写任务。 |
| 缓存 | `performance.pattern_cache` 控制样板输入校验和容器返还物缓存；网络供应方排序后的样板缓存标记修复也受总开关控制。 |
| 存储、总线与无限供应 | 存储总线候选槽索引、输入输出总线路由提示、复用外部库存访问和跳过无效探测；跟踪挂载元件。无限选项可改变明确标记来源的可取出量、列表和合成模拟。单独加标签或使用大数值不会改变原生 AE2。 |
| 终端、菜单、控件与绘制 | 数量输入、确认菜单、计划界面与合成树、CPU 状态排序和精确数量/提示；样板筛选、来源提示、组/槽控件、框选及原子剪切粘贴；快捷键、鼠标和绘制事件、ME 物品操作及服务端抽取；无限数量缩写和元件预览。 |
| 载荷与编解码 | 同步登录/重载设置、计算进度与路径、精确数量及材料，处理图请求与回复、等待补料、样板移动和物品抽取。另有 AE2 自身 `CraftingStatus` 的精确计数与批次读写扩展。**关闭时不注册、不发送或处理本模组载荷，AE2 原生数据包没有额外字节。** |
| 可选联动 | AdvancedAE 量子 CPU 执行与存档、Data Energistics 虚拟订单、无用之物/ExtendedAE Plus 智能倍增及 Omni/Molecular 批次适配、AE2 Crafting Tree 的数量与控件、ExtendedAE 与 AE2WTLib 终端及无线数量、JEI 菜单和书签、Configured 嵌套配置保存及翻译。关闭时不安装这些补丁或适配器。 |
| 公开 API | 第三方显式调用 AELIS/旧 MaxFast、附加计划元数据或注册菜单动作，都不能在关闭时让原生 AE2 启用增强。公开 Java 类型、纯数据与元数据查询、配置、翻译和无限元件标签仍存在。详见[关闭时的接口行为](docs/API_INTEGRATION_ZH.md#启动模式与接口调用)。 |

### 其他配置项

上方配置表中的原版 AE2 行为选项，除总开关本身外，**仅在总开关开启时生效**，
即使缓存或界面选项的默认值为 `true`。配置名称、说明、分组和枚举均有中英文翻译；
开启时也会适配 Configured 2.6.3。生成的 TOML 注释提供双语说明、数值范围和可选值，
直接编辑配置文件时请使用表中的原始枚举标识。
订单模式的三个档位控制数量输入：`DISABLED` 沿用宿主输入，`LONG_MAX` 扩展至有符号
64 位上限，`BIG_INTEGER` 允许任意精度输入。提交调用宿主的 `confirm → planJob`，保留
原 requester 和 Future；重新规划与返回也通过宿主方法保留已提交的数量。数量模式不会
开启 AELIS 或选择外部规划器。标准合成服务边界为 long；AELIS 可读取完整 BigInteger
请求，其他规划器仍遵循其自身的数量能力。总开关开启时，大整数规划选项只控制自动规划的
精确算术偏好，不会降低显式精确 API 请求的精度。不能把 long 投影当作完整订单或无限来源。

总开关开启后，新界面默认启用。客户端配置文件已有的 `[crafting.aelis]` 节中，设置
`enable_plan_screen = false` 即可关闭；配置重新加载后，已经打开的新界面也会切回
AE2 原版确认界面。此项只控制当前客户端的界面，不影响服务端规划和合成执行。
启用时，打开合成确认或重新规划都会在新界面显示等待状态。AELIS 结果留在新界面；
AE2 原生和外部规划器的结果会切回原版确认视图，不添加规划器标签。
AELIS 的详细阶段和实际进度受 `crafting.enable_progress_display` 控制，关闭时新界面仍显示等待动画。

材料列表和合成树使用同一计划。依赖图按需加载，节点尺寸随自身文本调整，只有存在
循环合成量时才增加对应行。操作提示自动换行，紧凑布局使用“图示说明”悬浮提示。
依赖图固定上限为 512 个材料节点、2048 条边，没有单独配置项；受限时可切回材料列表
查看完整汇总。调整布局和节点位置不会改变配方或合成执行。

无限元件通过标签、运行标记或明确兼容来源识别；普通大容量元件不会因数字很大
被视为无限。修改已有节后重启，旧配置迁移会保存备份。诊断选项供兼容联动读取。
未安装可选附属时，本模组不会输出对应的缺类警告。警告和错误使用单行摘要，
同类重复故障每分钟最多记录一次。所有机器共用每分钟
最多 8 条警告、4 条错误的独立滚动限额。

### 增强 ME 设备

粉色增强设备不依赖 AELIS，不改变原版设备。修改服务端（单人存档则为本地实例）的 `config/appliedenhancements-common.toml` 后重启：

- `[enhanced_me]` 下 `interface_slot_limit`：增强 ME 接口的单槽容量和补货目标的上限。
- `import_bus_transfer_limit`：增强输入总线每次工作最多搬运的总量。
- `export_bus_transfer_limit`：增强输出总线每次工作最多搬运的总量。

三个值均可设为 `1` 至 `9223372036854775807`，默认都是 `9223372036854775807`。使用原生单位（物品个数、流体毫桶等）。实际搬运受来源、目的地容量和 AE2 网络状态限制；支持 long 的 AE2 相邻库存能在一次操作中搬运 long 数量。普通 NeoForge 物品／流体能力仍用 `int`，普通箱子的堆叠和槽位容量不会改变。
调低接口上限不会删除已有库存。超过新上限的槽位仍可取出物品，降到上限以下后才能继续存入。
