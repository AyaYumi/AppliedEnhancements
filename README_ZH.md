# Applied Enhancements

[English](README.md) · [接口文档](docs/API_INTEGRATION_ZH.md) · [配置参考](CONFIGURATION.md)

Applied Enhancements **1.1.9** 为 Minecraft 1.21.1 / NeoForge 提供 AE2 合成、
存储访问和样板终端增强，支持精确规划、循环 CPU 执行、共享批量投料与材料所有权
事务，以及样板终端工具。

**默认保留原生 AE2。** 下表中的原版 AE2 增强需要在启动时开启总开关
`crafting.aelis.enable_automatic_planner = true`，包括缓存优化、终端工具以及附属通过 API 显式调用的增强。

## 功能

| 领域 | 当前行为 |
| --- | --- |
| 合成订单 | 原生、long、BigInteger 三档数量输入；提交后继续沿用宿主确认菜单流程 |
| AELIS 规划 | 单次会话缓存、精确材料/字节元数据、循环求解和受限安全回退 |
| 计划确认 | 紧凑 AELIS 界面、精确材料列、循环数量、筛选搜索、JEI 缺料书签及可单独拖动节点的紧凑合成依赖树 |
| 循环执行 | 共享保护库存视图、当前阶段次数上限、拒收回滚与产物回收 |
| 手动确认 | 多个确认页之间预留有限材料；明确的无限来源不参与有限锁定 |
| 存储性能 | 样板与容器缓存、存储总线候选槽索引、输入输出总线提示 |
| 无限元件 | 标签、运行标记和明确兼容元件；不凭巨大有限数值推断无限 |
| 样板终端 | 重复/失效筛选、框选、原子剪切粘贴、快速移动接入 |
| 物品菜单 | ME 网络操作及可选 JEI 配方、搜索、抽取、作弊权限联动 |
| 日志 | 不输出规划追踪或启动配置详情；故障日志按类别及严重程度全局限流 |

巨型 TNT 不依赖 AELIS，用 `/give @s appliedenhancements:giant_tnt` 获取。
放置后右键底部，在 AE2 风格面板中设置并保存 X、Y、Z 三轴边长（各 16–80 格）。
保存后用打火石或重新输入红石信号即可点燃，约 4 秒后爆炸。
爆破以 TNT 为中心清除长方体范围内可破坏的方块，不越过世界边界和建筑高度，不加载额外区块。
爆破不伤害实体，不掉落方块或容器内物品。

**增强 ME 接口、增强 ME 输入总线、增强 ME 输出总线**可在 AE2 创造栏中找到，不依赖 AELIS。单槽容量和两种总线的单次搬运上限可在 [`[enhanced_me]`](CONFIGURATION.md#增强-me-设备) 分别设置，默认都是 `9223372036854775807`。

## 安装

需要 Java 21、Minecraft 1.21.1、NeoForge 21.1.220+、AE2 19.2.17+。
默认开发构建使用 NeoForge 21.1.248、AE2 19.2.18 和 JEI 19.70.0.469（Beta）。
JEI 仍为可选，支持 19.27.0+；JEI 19.70.0.469 自身需要 NeoForge 21.1.238+。
ExtendedAE、AE2WTLib、AdvancedAE 和其他附属兼容均为可选；内部接口变化后的新版
仍需实际运行验证。

将 `appliedenhancements-1.1.9.jar` 放入客户端和服务端的 `mods` 目录。两端
使用相同构建和相同的总开关值，并完整重启。开启端要求本模组载荷协议 `12`，
关闭端不注册本模组的网络通道；模式不一致时无法连接。
附属使用独立安装的公开 API，不嵌入本模组。

## 配置与操作

配置位于各自实例的 `config/appliedenhancements-common.toml`。在已有的 `[crafting.aelis]`
节中设置 `enable_automatic_planner`。为 `false`（默认）时，本模组不应用任何 Mixin 或访问器，
也不注册载荷；AE2 使用自身的规划、CPU 存档、存储、界面和网络格式。重载配置不能切换模式。
**切换为关闭前，先完成或取消正在执行的 AELIS 订单**；本模组不会转换运行中的任务或改写 CPU 数据。

总开关开启后，进度显示与增强材料预览默认关闭，缓存与存储优化默认开启。
订单模式只控制数量输入，提交后仍由宿主选择规划器并管理确认流程。详见[配置与影响范围](CONFIGURATION.md#中文)。

样板快速移动默认右键，物品操作默认 Alt＋右键，两项独立绑定且只在 GUI 内生效。
服务端重新验证权限、源物品和容量。JEI 给予物品沿用 JEI 的同步作弊权限。

启用 AELIS 计划界面且布局尺寸适用时，打开合成确认就会显示专属等待页，重新规划时也是如此。
AELIS 结果留在专属界面；AE2 原生和外部规划器的结果会切回原版确认视图，不添加规划器标签。
缺失材料高亮显示，并可通过 JEI 一键收藏。开始按钮不可用时按住 Shift 可提交
等待补料的订单，仍需可用 CPU 及足够的存储容量，不会生成缺失材料或绕过服务端
提交检查。总开关开启后，AELIS 计划界面默认启用；将客户端配置中的
`crafting.aelis.enable_plan_screen` 设为 `false` 即可只保留 AE2 原版确认界面。

在“材料列表”和“合成树”之间切换查看计划。合成树支持搜索、缩放、拖动、折叠和全屏；
如果合成树被截断，请切回材料列表查看完整汇总。详见[配置参考](CONFIGURATION.md#其他配置项)。

无限来源须明确标记，如 `#appliedenhancements:infinite_storage_cells` 或
InfiniteStorageCellMarker；普通磁盘容量和 Long.MAX_VALUE 数量不代表无限供料。

## 接口

[中文接入](docs/API_INTEGRATION_ZH.md) · [English](docs/API_INTEGRATION.md)

公开包为 `com.appliedenhancements.api` 及其 client 子包。依赖使用 compileOnly，
运行时单独安装匹配版本。关闭总开关后，公开类型和纯元数据查询仍可用，但显式调用规划器、
精确服务或终端 API 都不会让原生 AE2 启用增强。开启后，在服务器线程访问实时世界数据，
异步等待规划 Future。复制计划时保留精确元数据，CPU 自行验证执行能力，材料持久接收后确认一次所有权。
内部 runtime、Mixin 和载荷类不是稳定接入点。旧 MaxFast 门面保留 1.0.3 Java 兼容。

## 构建与验证

```powershell
.\gradlew.bat clean build apiJavadoc --no-configuration-cache
```

## 已知限制

逻辑数量和计划可用 BigInteger，实际 AE 库存、Provider 与很多附属边界仍为 long。
CPU 接受计划不等于获得精确执行能力。动态或不支持的循环保持各自失败/回退边界。
AELIS 缓存属于本次规划会话，超大合法数量仍会消耗时间与内存。

项目采用 [MIT 许可证](LICENSE)。
