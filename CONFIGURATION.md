# Configuration / 配置参考

Applied Enhancements **1.2.3-forge** for Minecraft **1.20.1 / Forge** reads its
settings from `config/appliedenhancements-common.toml` in each instance.

[中文说明](#中文) · [English API guide](docs/API_INTEGRATION.md) · [中文接口文档](docs/API_INTEGRATION_ZH.md)

## Runtime switch

AELIS starts disabled. With Configured installed in single-player, open
**Mods → Applied Enhancements → Config** to change the saved default. On a
dedicated server, edit the existing section in the server's config file.

```toml
[crafting.aelis]
enable_automatic_planner = true
```

Operators can also change the running setting during play.

| Command | Action |
| --- | --- |
| `/aelis` | Show the global setting |
| `/aelis true` | Turn the global setting on |
| `/aelis false` | Turn the global setting off |

When an add-on registers a grid provider, eligibility for new calculations follows the requesting grid with either setting.

Commands and `AelisPlannerControlApi.setEnabled(...)` change the running value.
Edit the config file to keep a default after restarting. A common config reload
applies the saved value again. Multiplayer clients follow the server's setting.

Calculations already accepted by AELIS and existing AELIS jobs keep their
planning and execution support after switching off. To recalculate an exact
request from an old confirmation screen, its grid must currently allow AELIS. Both settings use
network protocol `1.2.3-forge-1`, and the server synchronizes live changes to clients.
The standalone enhanced ME devices work with either setting.

### Recover a detached order

Use this when a managed AELIS order has lost its connection to the original CPU
or ME network and automatic recovery cannot reconnect it.

1. As an operator, run the command in the destination network's dimension.
   Saved tickets are shared across dimensions. Type `/aelis recover ` and press
   **Tab** to choose a ticket.
2. Find a loaded, active ME block, such as an ME Drive, on the network that
   should receive the materials. Use its coordinates for the command below.
3. Run `/aelis recover <ticket> <x> <y> <z>` to cancel the detached order and
   return the materials still held in its saved CPU inventory.
4. If the command reports a remainder, make room in the destination network
   and run it again with the same ticket. The remainder stays saved between
   attempts and across restarts.

Materials already sent to providers stay with those providers. This command is
also available while AELIS is disabled.

## Options

The integration options below apply while AELIS is enabled. Existing AELIS jobs
also retain the options they need to finish. Enhanced device limits are listed
in their own section further down.

| Config path | Default | What it controls |
| --- | --- | --- |
| `crafting.max_crafting_order_amount` | `DISABLED` | Quantity input mode. Use one of the three values listed below |
| `crafting.enable_progress_display` | `false` | Show calculation progress and the selected planner |
| `crafting.enable_enhanced_material_calculation` | `false` | Show enhanced stored, crafted and missing counts in material previews |
| `crafting.aelis.enable_automatic_planner` | `false` | Set the saved default for AELIS planning and its integration APIs |
| `crafting.aelis.enable_plan_screen` | `true` | Use the AELIS confirmation screen on this client |
| `crafting.aelis.tree_focus_auto_threshold` | `512` | Automatically open Craft Tree in Focus mode at or above this node count (`0` disables auto-switching) |
| `crafting.aelis.enable_big_integer_planning` | `true` | Use exact arithmetic for large automatic AELIS requests. Explicit exact API requests keep their precision with either value |
| `crafting.aelis.max_nodes` | `100000` | Maximum nodes analyzed per planning attempt, from `1000` to `1000000` |
| `crafting.aelis.compile_budget_ms` | `2000` | Time allowed to analyze a plan, from `100` to `30000` milliseconds per attempt |
| `crafting.aelis.enable_diagnostics` | `false` | Allow linked integrations that read this setting to enable diagnostic logging |
| `crafting.aelis.cycle_solver.max_scc_nodes` | `256` | Maximum material nodes in one connected recipe cycle, from `4` to `1024` |
| `crafting.aelis.cycle_solver.max_search_states` | `1000000` | Maximum candidate states searched for a cycle, from `1000` to `10000000` |
| `crafting.aelis.cycle_solver.budget_ms` | `1000` | Time allowed for one global or local cycle solve, from `10` to `5000` milliseconds |
| `crafting.aelis.cycle_solver.seed_policy` | `PRESERVE_MINIMUM` | Choose how much starter material to leave after a cycle finishes |
| `performance.pattern_cache.enabled` | `true` | Cache pattern-input checks and container returns |
| `performance.pattern_cache.max_entries_per_pattern` | `32` | Cached entries kept per pattern, from `8` to `256` |
| `performance.storage_bus.enable_slot_index` | `true` | Reuse an index of candidate item slots on storage buses |
| `performance.io_bus.enable_slot_routing` | `true` | Reuse checked source and destination slots on import/export buses |
| `storage.infinite.enable_listing_limit_bypass` | `false` | Allow explicitly recognized infinite cells to supply permitted items beyond finite listing limits |

Config screens translate option names, descriptions and enum choices into
English and Simplified Chinese. Generated TOML comments include both languages,
ranges and allowed values. With AELIS enabled, Configured 2.6.3 also uses the
translated labels and tooltips. When editing TOML directly, enter the stored
values exactly as shown below.

| Stored value | English label | 中文显示 |
| --- | --- | --- |
| `DISABLED` | Native AE2 | AE2 原生处理 |
| `LONG_MAX` | Up to 64-bit Integer Limit | 64 位整数上限 |
| `BIG_INTEGER` | Arbitrary-Precision Quantities | 任意精度数量 |
| `PRESERVE_MINIMUM` | Preserve Minimum Seeds | 保留最低种子 |
| `MAX_THROUGHPUT` | Maximum Throughput | 最大吞吐量 |

`PRESERVE_MINIMUM` leaves the proven minimum starter materials for a later
order. `MAX_THROUGHPUT` allows the current order to consume all available cycle
materials.

## What the master switch covers

The hooks and network channels are registered at startup, so the setting can
change during play.

| Area | Behavior with AELIS enabled |
| --- | --- |
| Planning and confirmation | Calculate supported recipe cycles, track exact quantities and crafting bytes, and reserve finite materials while confirmation screens are open. The plan screen can submit orders that wait for missing inputs |
| CPU execution and saves | Limit cycle batches, retain required starter materials, track returned products, and finish the job once its cycle work is complete. Existing jobs keep this support after switching off |
| Pattern caches | Cache pattern-input checks and container returns. Mark the network's sorted pattern list as up to date after sorting |
| Storage and buses | Index candidate storage-bus slots and reuse checked import/export routes. Validate cached results and use AE2's full lookup when needed |
| Infinite supply | Track mounted cells and their access rules. With the infinite option enabled, recognized sources supply accepted keys during extraction, listing and crafting simulation |
| Screens and controls | Extend quantity input, show plan and CPU details, and add pattern filtering, selection, Cut/Paste, Quick Move and ME item actions |
| Networking | Synchronize the live setting and exact crafting status using the same registered channels in both modes |
| Optional addons | Use the relevant bridges when a supported addon is installed |
| Public APIs | Follow each API's enabled and disabled behavior, as described in the integration guide |

The API guide lists the return values and exceptions to handle when AELIS is
disabled. [Live switch and API calls](docs/API_INTEGRATION.md#startup-mode-and-api-calls)

## Enhanced ME devices

These settings control the standalone pink devices in either AELIS mode. Edit
the server's config file, or the local instance's file in single-player. The
limits take effect when the updated common config loads.

```toml
[enhanced_me]
interface_slot_limit = 9223372036854775807
import_bus_transfer_limit = 9223372036854775807
export_bus_transfer_limit = 9223372036854775807
```

| Setting | Limit applied to |
| --- | --- |
| `interface_slot_limit` | Each interface slot's capacity and stock target |
| `import_bus_transfer_limit` | The total moved by one import-bus work cycle |
| `export_bus_transfer_limit` | The total moved by one export-bus work cycle |

Each value accepts an integer from `1` to `9223372036854775807`. Amounts use the
storage type's native units, such as individual items or millibuckets of fluid.
Bus limits cover all filters together. Actual transfers depend on stock,
destination capacity and the ME network. A connected AE2 inventory with 64-bit
support can move that quantity in one operation. Standard Forge item and
fluid handlers use 32-bit counts, and ordinary chests keep their usual slot
and stack sizes.

If you lower an interface limit, existing contents stay available for extraction.
An over-limit slot accepts more once its contents fall below the new limit.

### Buffered materials and interrupted transfers

When a bus holds an undelivered remainder, it saves that remainder and tries to
deposit it into the ME network before starting another transfer. Retries obey
the redstone card, so pulse mode needs a new pulse. The buffer persists across
saves and is carried in the part item when you dismantle the bus.

An inventory call can fail after moving some materials. If extraction or
insertion throws, or extraction returns an unexpected material that cannot be
returned, the bus saves a transfer record and pauses automatic retries. Check
the warning for the bus location, material, stage and attempted quantity.

For administrator recovery, the dismantled part's item NBT contains the
following records.

| Data key | Contents |
| --- | --- |
| `appliedenhancements:pending_transfer` | Material key and recorded amount |
| `appliedenhancements:unconfirmed_transfer` | Quantity whose actual transfer needs checking |
| `appliedenhancements:unconfirmed_stage` | `extract`, `insert` or `unexpected_key`, identifying the operation to check |

Check the source and destination inventories against the record first. Keep only
the confirmed undelivered remainder, then clear the unconfirmed marker. A part
reinstalled with the unresolved marker stays paused.

## Planning and reservations

### Choose the confirmation screen

The AELIS confirmation screen starts enabled when AELIS is on. To use AE2's
original screen, set `enable_plan_screen = false` in the client's existing
`[crafting.aelis]` section. When that change is loaded, an open AELIS screen also
returns to AE2's view. This preference controls the local presentation. The
server continues planning and executing jobs according to its own AELIS setting.

With the screen enabled, opening confirmation or recalculating shows a waiting
view. An AELIS order that falls back stays on that screen with an “AE2 compatibility”
label and uses AE2's normal start and inventory rules. Direct AE2 and external orders
use the original view. Set `crafting.enable_progress_display = true` to
show detailed planning phases and measured progress. The waiting animation runs
with either progress setting.

### Read and navigate the tree

**Materials** and **Craft Tree** show the same plan (right-click a material row to
locate it in Craft Tree). Open Craft Tree to inspect connections in **Graph**,
**Outline**, or three-column **Focus** view (large graphs open in Focus automatically
at `crafting.aelis.tree_focus_auto_threshold`).

- In **Graph** view, drag a card to move it or drag empty space to pan. Use the toolbar
  to switch vertical/horizontal orientation, hide stock-satisfied leaves, jump to the
  next missing node, toggle the details inspector, or reset layout and folds.
- Scroll over the canvas or use `−` / `+` to zoom. Click the percentage to fit
  the tree to the canvas.
- Click a cycle-group heading to fold or expand it. External connections remain
  attached while folded, and cycle headers show catalyst/carrier roles and seed counts.
- Click a card to inspect it. The right panel shows the item, quantities, upstream
  consumers, and direct inputs; click any consumer or input to jump to its card.
- Search or filter to find materials. Press **Enter** in the tree search to jump to
  a match, or **Shift + Enter** to go to the previous one. Zoom out for an overview;
  click a node to zoom back in. Dashed connections in the detailed view indicate
  alternative inputs.
- Open **Fullscreen** for more room, and press **Esc** to return.

The cyclic quantity is included in the total crafted quantity. Hover over an item
to read full values. The tree displays up to **16,384 distinct materials and
65,536 connections**. If the tree is incomplete, use **Materials** for the full
quantity summary. `crafting.aelis.max_nodes` limits how much the planner can
analyze; it does not raise the tree’s display limit.

### Enter large quantities

While AELIS is enabled, set `crafting.max_crafting_order_amount` to choose an
input range.

- `DISABLED` uses the host menu's original quantity field.
- `LONG_MAX` allows amounts up to `9223372036854775807`.
- `BIG_INTEGER` allows arbitrary-precision input.

Submit and replan through the host's normal confirmation flow. Back and replan
preserve the submitted amount. The host chooses the planner and keeps its
requester and asynchronous result. AELIS can read the exact BigInteger request
at the standard long-based service boundary. Other planners use their own
numeric limits, and the CPU needs appropriate support to execute exact orders.

### Materials held by open confirmations

Open AELIS confirmation screens reserve finite stock. New plans and extraction
requests use what remains after those reservations. Recognized infinite sources
stay available, based on the current cell and its access rules.

## Native arithmetic and remaining checks

With AELIS enabled, native AE2 calculations can continue when quantities exceed
64-bit arithmetic. The integration keeps exact task accounting where supported
and uses capped values for long-based progress displays. CPU operations still
check thread and side, real materials, ownership and destination capacity.
When AELIS is disabled, native AE2 uses its own arithmetic.

## Migration and logs

Old configuration files are backed up when their settings move into the current
sections. Numeric order settings migrate to the three-choice quantity mode.
With AELIS enabled, the Configured compatibility patch preserves unchanged
nested settings when saving.

The diagnostics option is available for linked integrations that read it and
starts disabled. Recoverable faults give a one-line cause. A failed crafting
calculation reports the requested resource, amount, planner and cause on one line. Each fault
category is logged at most once per minute, and all machines share separate
rolling limits of **eight warnings and four errors per minute**. Each severity
keeps up to 128 category histories, with additional categories sharing a
cooldown. Material handling follows the same rejection, retry and cancellation
rules even when a repeated log message is suppressed.

## 中文

配置文件位于当前实例的 `config/appliedenhancements-common.toml`。
单人游戏安装 Configured 后，可通过「模组 → Applied Enhancements → 配置」修改，专用服务端应修改服务器上的文件。

### 实时开关

AELIS 默认关闭。要让它在启动后开启，在已有的配置节中设置以下选项。

```toml
[crafting.aelis]
enable_automatic_planner = true
```

管理员也可在游戏中直接切换。

| 命令 | 作用 |
| --- | --- |
| `/aelis` | 查看全局开关 |
| `/aelis true` | 打开全局开关 |
| `/aelis false` | 关闭全局开关 |

附属模组注册网络判定后，在这两种设置下都由发起请求的网络决定是否启用 AELIS。

命令和 `AelisPlannerControlApi.setEnabled(...)` 修改本次运行中的状态。
要保留重启后的默认值，请修改配置文件。重新加载通用配置后，会再次使用文件中保存的值。
联机时以服务端为准，服务端会把实时开关同步给客户端，两种状态都使用网络协议 `1.2.3-forge-1`。

关闭后，已经被 AELIS 接受的计算和已有订单继续获得规划、执行支持。
在旧确认页重新计算精确数量的请求时，该网络须仍可使用 AELIS。
增强 ME 设备在两种状态下都可使用。

### 恢复脱离的订单

托管 AELIS 订单与原 CPU 或 ME 网络失去连接，且自动恢复无法重新连接时，可由管理员处理。

1. 在接收材料的网络所在维度执行操作，输入 `/aelis recover ` 后按 **Tab** 选择票据。所有维度共用已保存的票据。
2. 在接收材料的网络上找到一个位于已加载区块内、处于活动状态的 ME 方块，例如 ME 驱动器，记下坐标。
3. 执行 `/aelis recover <票据> <x> <y> <z>`，取消这份脱离的订单，并将其已保存 CPU 库存中的材料存入目标网络。
4. 如果提示仍有余量，先给目标网络腾出空间，再用同一票据重试。剩余材料会保存在存档中，重启后也可继续处理。

已经送到提供器或机器里的材料仍留在那里。AELIS 关闭时也可使用这条命令。

### 总开关涵盖的改动

相关钩子和网络通道在启动时注册，因此可以在游戏中切换开关。

| 范围 | 开启 AELIS 后的行为 |
| --- | --- |
| 规划与确认 | 计算支持的循环配方，记录精确材料数量和合成所需字节，并为打开的确认页预留有限材料。计划界面可以提交等待补料的订单 |
| CPU 与存档 | 限制循环投料批次，保留所需启动材料，登记返回产物，并在循环工作完成后结束订单。关闭后，已有订单继续获得这些支持 |
| 样板缓存 | 缓存输入检查和容器返回物，排序后将网络样板列表标记为已更新 |
| 存储与总线 | 索引存储总线的候选槽位，复用经过检查的输入、输出路径。使用前核对缓存，必要时执行 AE2 的完整查找 |
| 无限供应 | 跟踪已挂载元件及访问规则。开启无限选项后，已识别的来源可在抽取、列表和合成模拟中供应其允许取出的物资 |
| 界面与操作 | 扩展数量输入，显示计划和 CPU 明细，提供样板筛选、选择、剪切粘贴、快速移动及 ME 物品操作 |
| 网络同步 | 同步实时开关和精确合成状态，两种模式共用已注册的通道 |
| 可选附属 | 安装支持的附属后，使用对应联动 |
| 公开接口 | 按接入指南处理开启、关闭两种状态下的返回值和异常 |

接口在关闭时的具体行为见开发者文档。[实时开关与接口调用](docs/API_INTEGRATION_ZH.md#启动模式与接口调用)

### 其他配置项

下面的联动选项在开启 AELIS 后生效，已有订单也会保留完成任务所需的支持。
增强 ME 设备的独立上限见后面的设备一节。

| 配置路径 | 默认值 | 用途 |
| --- | --- | --- |
| `crafting.max_crafting_order_amount` | `DISABLED` | 选择数量输入范围，三种取值见下方说明 |
| `crafting.enable_progress_display` | `false` | 显示计算进度和所用规划器 |
| `crafting.enable_enhanced_material_calculation` | `false` | 在材料预览中显示增强的库存、合成量和缺料统计 |
| `crafting.aelis.enable_automatic_planner` | `false` | 保存 AELIS 规划和相关接口的默认开关 |
| `crafting.aelis.enable_plan_screen` | `true` | 在当前客户端使用 AELIS 确认界面 |
| `crafting.aelis.tree_focus_auto_threshold` | `512` | 合成树节点数达到该阈值时自动进入三栏聚焦视角（设为 `0` 关闭自动切换） |
| `crafting.aelis.enable_big_integer_planning` | `true` | 对自动发起的大数量 AELIS 请求使用精确计算。显式精确 API 请求在两种取值下都保留精度 |
| `crafting.aelis.max_nodes` | `100000` | 每次规划最多分析的节点数，可设为 `1000` 至 `1000000` |
| `crafting.aelis.compile_budget_ms` | `2000` | 每次分析计划的时间预算，可设为 `100` 至 `30000` 毫秒 |
| `crafting.aelis.enable_diagnostics` | `false` | 供读取此选项的联动模组开启诊断日志 |
| `crafting.aelis.cycle_solver.max_scc_nodes` | `256` | 一个相互依赖的循环中最多包含的材料节点数，可设为 `4` 至 `1024` |
| `crafting.aelis.cycle_solver.max_search_states` | `1000000` | 一次循环最多搜索的候选状态数，可设为 `1000` 至 `10000000` |
| `crafting.aelis.cycle_solver.budget_ms` | `1000` | 一次全局或局部循环计算的时间预算，可设为 `10` 至 `5000` 毫秒 |
| `crafting.aelis.cycle_solver.seed_policy` | `PRESERVE_MINIMUM` | 选择循环完成后如何保留启动材料 |
| `performance.pattern_cache.enabled` | `true` | 缓存样板输入检查和容器返回物 |
| `performance.pattern_cache.max_entries_per_pattern` | `32` | 每张样板保留的缓存条数，可设为 `8` 至 `256` |
| `performance.storage_bus.enable_slot_index` | `true` | 复用物品存储总线的候选槽位索引 |
| `performance.io_bus.enable_slot_routing` | `true` | 复用输入、输出总线中已检查的来源和目标槽位 |
| `storage.infinite.enable_listing_limit_bypass` | `false` | 允许明确识别的无限元件按访问规则供料，超出有限列表数量 |

配置界面的名称、说明和枚举取值提供中英文翻译。生成的 TOML 注释也包含双语说明、范围和可选值。
开启 AELIS 后，Configured 2.6.3 会使用翻译后的标签和提示。直接编辑 TOML 时，请填写下表的原始标识。

| 原始标识 | 界面显示 | 使用效果 |
| --- | --- | --- |
| `DISABLED` | AE2 原生处理 | 使用原有菜单的数量输入 |
| `LONG_MAX` | 64 位整数上限 | 允许输入至 `9223372036854775807` |
| `BIG_INTEGER` | 任意精度数量 | 允许输入更大的整数数量 |
| `PRESERVE_MINIMUM` | 保留最低种子 | 为后续订单保留已经验证够用的最低启动材料 |
| `MAX_THROUGHPUT` | 最大吞吐量 | 允许当前订单用完可用的循环材料 |

提交、返回和重新规划继续使用原有确认流程，并保留输入数量。具体由原菜单选择规划器，
AELIS 可在标准 long 合成服务处读取完整的大整数请求。其他规划器使用各自支持的数量范围，
CPU 执行精确订单也需要相应支持。

### 合成计划界面

AELIS 开启时，新确认界面默认启用。想使用 AE2 原有界面，可在客户端已有的
`[crafting.aelis]` 节中设置 `enable_plan_screen = false`。
加载该设置后，已打开的新界面也会回到 AE2 视图。这个选项只控制当前客户端的显示，
服务端照自己的开关继续规划和执行。

启用时，打开确认页或重新计算会先显示等待状态。AELIS 订单回退后仍在当前页显示材料清单，
标明「AE2 兼容执行」，并使用 AE2 常规开工和库存规则。直接使用 AE2 或外部规划器的订单沿用原有视图。
将 `crafting.enable_progress_display` 设为 `true` 可显示详细阶段和实际进度。
两种进度设置下都会显示等待动画。

「材料列表」和「合成树」使用同一份计划（右键材料行可在合成树中定位对应节点）。切到合成树后，可在**图谱**、**大纲**与三栏**聚焦**视角间切换（节点数达到 `crafting.aelis.tree_focus_auto_threshold` 时自动进入聚焦视角）。

- 在图谱视角中，拖动物品卡片调整位置，拖动空白处平移画布；可用工具栏切换纵横布局、隐藏已充足叶子分支、跳转下一个缺料节点、收起/展开详情面板，或重置拖拽与折叠状态。
- 在画布上滚动或点击 `−` / `+` 缩放，点击百分比让整张树适应画布。
- 点击循环组标题折叠或展开，折叠后跨组连线仍连接到分组，并显示催化剂/中转角色与种子借用/保留/缺口数量。
- 点击卡片查看详情。右侧面板显示物品、数量明细、用于合成（上游）和直接依赖，点击任意上下游项可跳转定位。
- 用搜索和筛选查找材料。在合成树搜索框中按 **回车** 定位匹配项，按 **Shift + 回车** 找上一项。
  缩小后可看总览，点击节点可以放大。详细视图中的虚线表示可选输入。
- 点击「全屏」扩大区域，按 **Esc** 返回。

「其中循环」是计划合成量中通过循环配方制作的部分。悬停物品可查看完整数量。
合成树最多显示 **16,384 个不同材料、65,536 条连线**。图不完整时，可切回「材料列表」查看完整数量汇总。
`crafting.aelis.max_nodes` 控制规划器能分析多少节点，不会提高合成树的显示上限。

打开的 AELIS 确认页会预留有限库存，其他新计划和抽取操作使用扣除预留后的余量。
无限来源按当前元件及访问规则识别，可继续参与供料。

### 增强 ME 设备

这些设置控制独立的粉色设备，在两种 AELIS 状态下都可用。
修改服务端的配置文件，单人游戏则修改本地实例。更新后的通用配置加载后，新上限即可生效。

```toml
[enhanced_me]
interface_slot_limit = 9223372036854775807
import_bus_transfer_limit = 9223372036854775807
export_bus_transfer_limit = 9223372036854775807
```

| 设置 | 上限适用范围 |
| --- | --- |
| `interface_slot_limit` | 增强 ME 接口每个槽位的容量和补货目标 |
| `import_bus_transfer_limit` | 增强 ME 输入总线每次工作的搬运总量 |
| `export_bus_transfer_limit` | 增强 ME 输出总线每次工作的搬运总量 |

每项可设为 `1` 至 `9223372036854775807`，使用对应存储类型的原生单位，例如物品个数或流体毫桶。
总线按全部筛选项合计，实际搬运受库存、目标空间和 ME 网络限制。
支持 64 位数量的相邻 AE2 库存可以单次搬运相应数量。普通 Forge 物品、流体接口使用 32 位数量，
普通箱子也保留自身的槽位和堆叠容量。

调低接口上限后，原有物资仍可取出。超过上限的槽位在数量降到新上限以下后，可继续存入。

总线会保存未交付的余量，先尝试存回 ME 网络，再开始新的搬运。重试遵守红石卡设置，
脉冲模式需要新脉冲。缓冲会随存档保存，拆下总线时也会保留在部件物品中。

如果库存抽取或写入中途抛出异常，或实际抽到了无法退回的其他物资，实际搬运量就需要核对。
总线会保存转移记录并暂停自动重试。日志会给出总线位置、物资、操作阶段和尝试数量。
管理员可在拆下的部件物品 NBT中查看记录。

| 数据键 | 内容 |
| --- | --- |
| `appliedenhancements:pending_transfer` | 记录的物资类型和数量 |
| `appliedenhancements:unconfirmed_transfer` | 需要核对实际转移情况的数量 |
| `appliedenhancements:unconfirmed_stage` | `extract` 表示抽取，`insert` 表示写入，`unexpected_key` 表示抽到了其他物资 |

先对照记录核对来源和目标库存，仅保留已确认尚未交付的余量，再清除未确认标记。
带有未处理标记的部件重新安装后仍会暂停。

### 大数量计算与日志

开启 AELIS 后，AE2 原生计算可在数量超过 64 位范围时继续进行。
联动会在支持的地方保留精确任务数量，并为使用 long 的进度显示提供封顶数值。
CPU 操作仍会检查执行线程、实际材料、交付归属和目标容量。关闭 AELIS 时，原生 AE2 使用自身的计算方式。

旧配置迁移到现有分组时会保存备份，旧的数字订单选项会转换成三档数量模式。
开启 AELIS 后，通过 Configured 保存配置会保留未修改的嵌套选项。

诊断选项默认关闭，供读取它的联动模组使用。可恢复的故障用一行说明原因，合成规划失败时会在同一行写明请求的物资、数量、使用的规划器和失败原因。同类故障每分钟最多记录一次，
所有机器共用滚动限额，每分钟最多 **8 条警告、4 条错误**。两种级别分别保留最多 128 类故障的记录，
超出的类别共用冷却时间。日志限流期间，材料的拒收、重试和订单取消仍按各自规则处理。
