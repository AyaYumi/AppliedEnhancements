package com.appliedenhancements;

import com.appliedenhancements.api.AelisCycleSeedPolicy;

import net.minecraftforge.common.ForgeConfigSpec;

/** Unified configuration for Applied Enhancements. */
public final class Config {
    public static final ForgeConfigSpec SPEC;

    // Crafting
    public static final ForgeConfigSpec.EnumValue<CraftingOrderMode> MAX_CRAFTING_ORDER_AMOUNT;
    public static final ForgeConfigSpec.BooleanValue ENABLE_PROGRESS_DISPLAY;
    public static final ForgeConfigSpec.BooleanValue ENABLE_ENHANCED_MATERIAL_CALCULATION;

    // Crafting / AELIS
    public static final ForgeConfigSpec.BooleanValue ENABLE_AUTOMATIC_AELIS_PLANNER;
    public static final ForgeConfigSpec.BooleanValue ENABLE_AELIS_PLAN_SCREEN;
    public static final ForgeConfigSpec.IntValue TREE_FOCUS_AUTO_THRESHOLD;
    public static final ForgeConfigSpec.BooleanValue ENABLE_AELIS_BIG_INTEGER_PLANNING;
    public static final ForgeConfigSpec.IntValue AELIS_MAX_NODES;
    public static final ForgeConfigSpec.IntValue AELIS_COMPILE_BUDGET_MS;
    public static final ForgeConfigSpec.BooleanValue AELIS_DIAGNOSTICS;
    public static final ForgeConfigSpec.IntValue CYCLE_SOLVER_MAX_SCC_NODES;
    public static final ForgeConfigSpec.IntValue CYCLE_SOLVER_MAX_SEARCH_STATES;
    public static final ForgeConfigSpec.IntValue CYCLE_SOLVER_BUDGET_MS;
    public static final ForgeConfigSpec.EnumValue<AelisCycleSeedPolicy> CYCLE_SEED_POLICY;

    // Performance
    public static final ForgeConfigSpec.BooleanValue ENABLE_PATTERN_CACHING;
    public static final ForgeConfigSpec.IntValue PATTERN_CACHE_SIZE;
    public static final ForgeConfigSpec.BooleanValue ENABLE_STORAGE_BUS_SLOT_INDEX;
    public static final ForgeConfigSpec.BooleanValue ENABLE_IO_BUS_OPTIMIZATION;

    // Storage
    public static final ForgeConfigSpec.BooleanValue ENABLE_INFINITE_STORAGE_LIMIT_BYPASS;

    // Standalone enhanced ME devices (independent of AELIS).
    public static final ForgeConfigSpec.LongValue ENHANCED_INTERFACE_SLOT_LIMIT;
    public static final ForgeConfigSpec.LongValue ENHANCED_IMPORT_BUS_TRANSFER_LIMIT;
    public static final ForgeConfigSpec.LongValue ENHANCED_EXPORT_BUS_TRANSFER_LIMIT;

    static {
        var builder = new ForgeConfigSpec.Builder();

        builder.comment(
                "AE2 crafting behavior and presentation",
                "AE2 合成行为与界面显示")
                .translation("appliedenhancements.config.section.crafting")
                .push("crafting");

        MAX_CRAFTING_ORDER_AMOUNT = builder
                .comment(
                        "Select the crafting order handling mode.",
                        "DISABLED leaves AE2's native handling untouched.",
                        "LONG_MAX enables the long-valued path up to Long.MAX_VALUE.",
                        "BIG_INTEGER also enables exact orders above Long.MAX_VALUE.",
                        "选择合成订单处理模式。",
                        "DISABLED 保持 AE2 原生处理，不接管合成数量。",
                        "LONG_MAX 启用 long 数值路径，最大为 Long.MAX_VALUE。",
                        "BIG_INTEGER 额外启用超过 Long.MAX_VALUE 的精确大整数订单。",
                        "Allowed values / 可选值: DISABLED, LONG_MAX, BIG_INTEGER",
                        "Default / 默认值: DISABLED")
                .translation("appliedenhancements.config.max_crafting_order_amount")
                .defineEnum("max_crafting_order_amount", CraftingOrderMode.DISABLED);

        ENABLE_PROGRESS_DISPLAY = builder
                .comment(
                        "Show crafting calculation progress and selected planner path.",
                        "显示合成计算进度与所选规划路径。",
                        "Default / 默认值: false")
                .translation("appliedenhancements.config.enable_progress_display")
                .define("enable_progress_display", false);

        ENABLE_ENHANCED_MATERIAL_CALCULATION = builder
                .comment(
                        "Enable enhanced material calculation in the crafting preview.",
                        "Shows accurate missing, stored, and crafting item counts.",
                        "在合成预览中启用增强材料计算。",
                        "显示准确的缺失、库存与待合成物品数量。",
                        "Default / 默认值: false")
                .translation("appliedenhancements.config.enable_enhanced_material_calculation")
                .define("enable_enhanced_material_calculation", false);

        builder.comment(
                "AELIS planner settings",
                "AELIS 规划器设置")
                .translation("appliedenhancements.config.section.aelis")
                .push("aelis");

        ENABLE_AUTOMATIC_AELIS_PLANNER = builder
                .comment(
                        "Enable AELIS planning and execution integration. Can be changed at runtime in the config screen.",
                        "Mod integrations can override it with AelisPlannerControlApi.setEnabled during startup.",
                        "In multiplayer, the server setting is authoritative and is synchronized to connected clients.",
                        "启用 AELIS 规划和执行兼容层，可在游戏内配置界面即时切换。",
                        "其他模组可在启动期间调用 AelisPlannerControlApi.setEnabled 调整开关。",
                        "多人游戏以服务器设置为准，并同步给已连接的客户端。",
                        "Default / 默认值: false")
                .translation("appliedenhancements.config.enable_automatic_aelis_planner")
                .define("enable_automatic_planner", false);

        ENABLE_AELIS_PLAN_SCREEN = builder
                .comment(
                        "Use the AELIS crafting-plan screen on this client.",
                        "Disable to use AE2's original confirmation screen without changing planning or execution.",
                        "在当前客户端使用 AELIS 合成计划新界面。",
                        "关闭后使用 AE2 原版确认界面，不影响规划与合成执行。",
                        "Default / 默认值: true")
                .translation("appliedenhancements.config.enable_aelis_plan_screen")
                .define("enable_plan_screen", true);

        TREE_FOCUS_AUTO_THRESHOLD = builder
                .comment(
                        "Automatically open Craft Tree in three-column Focus mode when the graph reaches this many nodes.",
                        "Set to 0 to disable automatic switching. You can still switch between Graph, Outline and Focus anytime.",
                        "合成树节点数达到该阈值时自动切换为三栏聚焦视角。",
                        "设为 0 可关闭自动切换。仍可随时手动在图谱、大纲和聚焦视角之间切换。",
                        "Range / 取值范围: 0 ~ 16384",
                        "Default / 默认值: 512")
                .translation("appliedenhancements.config.aelis_tree_focus_auto_threshold")
                .defineInRange("tree_focus_auto_threshold", 512, 0, 16384);

        ENABLE_AELIS_BIG_INTEGER_PLANNING = builder
                .comment(
                        "Use exact BigInteger arithmetic for AELIS orders and intermediate demands above Long.MAX_VALUE.",
                        "Long projections are for compatibility; CPUs decide execution and can read the exact execution API.",
                        "When disabled, automatic AELIS uses legacy long arithmetic; explicit exact API requests remain exact.",
                        "对超过 Long.MAX_VALUE 的订单和 AELIS 中间需求使用精确 BigInteger 算术。",
                        "long 投影仅供兼容；由 CPU 自行决定执行，并可读取精确执行 API。",
                        "关闭后，自动 AELIS 使用原有 long 算术；显式精确 API 请求仍使用大整数。",
                        "Default / 默认值: true")
                .translation("appliedenhancements.config.enable_aelis_big_integer_planning")
                .define("enable_big_integer_planning", true);

        AELIS_MAX_NODES = builder
                .comment(
                        "Maximum nodes analyzed by AELIS per attempt.",
                        "Higher values allow more complex recipes but use more memory.",
                        "AELIS 每次尝试允许分析的最大节点数。",
                        "数值越高，可处理的配方越复杂，但会占用更多内存。",
                        "Range / 取值范围: 1000 ~ 1000000",
                        "Default / 默认值: 100000")
                .translation("appliedenhancements.config.aelis_max_nodes")
                .defineInRange("max_nodes", 100000, 1000, 1000000);

        AELIS_COMPILE_BUDGET_MS = builder
                .comment(
                        "Compilation budget in milliseconds for each AELIS attempt.",
                        "Limits time spent analyzing the crafting tree before execution.",
                        "每次 AELIS 尝试的编译时间预算，单位为毫秒。",
                        "限制执行前分析合成树所花费的最长时间。",
                        "Range / 取值范围: 100 ~ 30000",
                        "Default / 默认值: 2000")
                .translation("appliedenhancements.config.aelis_compile_budget_ms")
                .defineInRange("compile_budget_ms", 2000, 100, 30000);

        // Existing OmniSequence versions link this field at runtime.
        AELIS_DIAGNOSTICS = builder
                .comment(
                        "Enable diagnostics in integrations that read this compatibility setting.",
                        "为读取此兼容配置的联动模组启用诊断日志。",
                        "Default / 默认值: false")
                .translation("appliedenhancements.config.aelis_diagnostics")
                .define("enable_diagnostics", false);

        builder.comment(
                "Bounded solver for cyclic crafting dependencies",
                "循环合成依赖的有界求解器")
                .translation("appliedenhancements.config.section.cycle_solver")
                .push("cycle_solver");

        CYCLE_SOLVER_MAX_SCC_NODES = builder
                .comment(
                        "Maximum material nodes in one strongly connected component.",
                        "单个强连通分量允许包含的最大材料节点数。",
                        "Range / 取值范围: 4 ~ 1024",
                        "Default / 默认值: 256")
                .translation("appliedenhancements.config.cycle_solver_max_scc_nodes")
                .defineInRange("max_scc_nodes", 256, 4, 1024);

        CYCLE_SOLVER_MAX_SEARCH_STATES = builder
                .comment(
                        "Maximum branch-search states for multi-candidate cyclic components.",
                        "多候选循环分量允许搜索的最大分支状态数。",
                        "Range / 取值范围: 1000 ~ 10000000",
                        "Default / 默认值: 1000000")
                .translation("appliedenhancements.config.cycle_solver_max_search_states")
                .defineInRange("max_search_states", 1_000_000, 1_000, 10_000_000);

        CYCLE_SOLVER_BUDGET_MS = builder
                .comment(
                        "Maximum time spent by one global or local cyclic solve in milliseconds.",
                        "单次全图或局部循环求解允许使用的最大时间（毫秒）。",
                        "Range / 取值范围: 10 ~ 5000",
                        "Default / 默认值: 1000")
                .translation("appliedenhancements.config.cycle_solver_budget_ms")
                .defineInRange("budget_ms", 1000, 10, 5000);

        CYCLE_SEED_POLICY = builder
                .comment(
                        "Policy for cycle startup materials after the proven cycle schedule finishes.",
                        "PRESERVE_MINIMUM keeps the minimum seed vector for the next order.",
                        "MAX_THROUGHPUT allows the current order to consume every cycle material.",
                        "已证明循环顺序执行完成后，启动材料的处理策略。",
                        "PRESERVE_MINIMUM 会为下一份订单保留最低种子向量。",
                        "MAX_THROUGHPUT 允许当前订单使用全部循环材料。",
                        "Allowed values / 可选值: PRESERVE_MINIMUM, MAX_THROUGHPUT",
                        "Default / 默认值: PRESERVE_MINIMUM")
                .translation("appliedenhancements.config.cycle_seed_policy")
                .defineEnum("seed_policy", AelisCycleSeedPolicy.PRESERVE_MINIMUM);

        builder.pop();

        builder.pop();
        builder.pop();

        builder.comment(
                "Performance optimizations with validation and native fallbacks",
                "带重新验证与原版回退的性能优化")
                .translation("appliedenhancements.config.section.performance")
                .push("performance");

        builder.comment(
                "Encoded-pattern cache settings",
                "编码样板缓存设置")
                .translation("appliedenhancements.config.section.pattern_cache")
                .push("pattern_cache");

        ENABLE_PATTERN_CACHING = builder
                .comment(
                        "Cache pattern input validation and container-return lookups.",
                        "Significantly improves large crafting calculations.",
                        "缓存样板输入有效性与容器返还物查询。",
                        "可显著提升大型合成计算的性能。",
                        "Default / 默认值: true")
                .translation("appliedenhancements.config.enable_pattern_caching")
                .define("enabled", true);

        PATTERN_CACHE_SIZE = builder
                .comment(
                        "Maximum multi-key cache entries retained per pattern.",
                        "Limits memory use while preserving useful cache diversity.",
                        "每张样板保留的多键缓存最大条目数。",
                        "在保留有效缓存多样性的同时限制内存占用。",
                        "Range / 取值范围: 8 ~ 256",
                        "Default / 默认值: 32")
                .translation("appliedenhancements.config.pattern_cache_size")
                .defineInRange("max_entries_per_pattern", 32, 8, 256);

        builder.pop();

        builder.comment(
                "Item storage-bus optimization",
                "物品存储总线优化")
                .translation("appliedenhancements.config.section.storage_bus")
                .push("storage_bus");

        ENABLE_STORAGE_BUS_SLOT_INDEX = builder
                .comment(
                        "Index candidate slots during AE2's existing external-inventory scan.",
                        "Cached slots are revalidated; incomplete results fall back to AE2's full scan.",
                        "在 AE2 原有外部库存扫描期间建立候选槽位索引。",
                        "缓存槽位会重新验证；结果不完整时回退 AE2 完整扫描。",
                        "Default / 默认值: true")
                .translation("appliedenhancements.config.enable_storage_bus_slot_index")
                .define("enable_slot_index", true);

        builder.pop();

        builder.comment(
                "Import and export bus optimization",
                "输入与输出总线优化")
                .translation("appliedenhancements.config.section.io_bus")
                .push("io_bus");

        ENABLE_IO_BUS_OPTIMIZATION = builder
                .comment(
                        "Reuse validated source and target slot hints for AE2 I/O buses.",
                        "Incomplete operations fall back to AE2's original slot routing.",
                        "为 AE2 输入与输出总线复用经过验证的来源及目标槽位提示。",
                        "操作结果不完整时回退 AE2 原始槽位路由。",
                        "Default / 默认值: true")
                .translation("appliedenhancements.config.enable_io_bus_optimization")
                .define("enable_slot_routing", true);

        builder.pop();
        builder.pop();

        builder.comment(
                "Storage behavior and representation",
                "存储行为与显示")
                .translation("appliedenhancements.config.section.storage")
                .push("storage");

        builder.comment(
                "Explicitly marked infinite storage cells",
                "显式标记的无限存储元件")
                .translation("appliedenhancements.config.section.infinite")
                .push("infinite");

        ENABLE_INFINITE_STORAGE_LIMIT_BYPASS = builder
                .comment(
                        "Allow unlimited extraction and planning supply for explicitly marked infinite cells.",
                        "Only keys accepted by the mounted cell's extraction checks are supplied; finite cells are unchanged.",
                        "Disable this to preserve the original cell behavior and reported quantities.",
                        "显式标记的无限元件可无限取出，规划中作为无限材料来源。",
                        "仅提供元件允许取出的物品，不改变普通有限元件。",
                        "关闭后保留元件原实现的行为与数量。",
                        "Default / 默认值: false")
                .translation("appliedenhancements.config.enable_infinite_storage_limit_bypass")
                .define("enable_listing_limit_bypass", false);

        builder.pop();
        builder.pop();

        builder.comment("Standalone enhanced ME devices", "独立增强 ME 设备")
                .translation("appliedenhancements.config.section.enhanced_me").push("enhanced_me");
        ENHANCED_INTERFACE_SLOT_LIMIT = builder
                .comment(
                        "Capacity of each enhanced ME interface slot in native units.",
                        "增强 ME 接口每个槽位的容量，使用原生单位。",
                        "Range / 取值范围: 1 ~ 9223372036854775807",
                        "Default / 默认值: 9223372036854775807")
                .translation("appliedenhancements.config.enhanced_interface_slot_limit")
                .defineInRange("interface_slot_limit", Long.MAX_VALUE, 1L, Long.MAX_VALUE);
        ENHANCED_IMPORT_BUS_TRANSFER_LIMIT = builder
                .comment(
                        "Total units an enhanced import bus can move in one operation.",
                        "增强输入总线单次操作最多搬运的总量。",
                        "Range / 取值范围: 1 ~ 9223372036854775807",
                        "Default / 默认值: 9223372036854775807")
                .translation("appliedenhancements.config.enhanced_import_bus_transfer_limit")
                .defineInRange("import_bus_transfer_limit", Long.MAX_VALUE, 1L, Long.MAX_VALUE);
        ENHANCED_EXPORT_BUS_TRANSFER_LIMIT = builder
                .comment(
                        "Total units an enhanced export bus can move in one operation.",
                        "增强输出总线单次操作最多搬运的总量。",
                        "Range / 取值范围: 1 ~ 9223372036854775807",
                        "Default / 默认值: 9223372036854775807")
                .translation("appliedenhancements.config.enhanced_export_bus_transfer_limit")
                .defineInRange("export_bus_transfer_limit", Long.MAX_VALUE, 1L, Long.MAX_VALUE);
        builder.pop();

        SPEC = builder.build();
    }

    private Config() {
    }

    public static boolean useIoBusOptimization() {
        return com.appliedenhancements.config.PlannerIntegration.enabled() && ENABLE_IO_BUS_OPTIMIZATION.get();
    }

    public static boolean useStorageBusSlotIndex() {
        return com.appliedenhancements.config.PlannerIntegration.enabled() && ENABLE_STORAGE_BUS_SLOT_INDEX.get();
    }
}
