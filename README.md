# Applied Enhancements

<p align="center">
  <img src="artwork/project-logo-ae-text.png" alt="Applied Enhancements" width="720">
</p>

[中文](README_ZH.md) · [API documentation](docs/API_INTEGRATION.md) · [Configuration](CONFIGURATION.md)

Applied Enhancements **1.2.3** adds crafting, storage and pattern-terminal tools
to AE2 on Minecraft **1.21.1 / NeoForge**. It helps you plan large orders, craft
recipes that depend on their own outputs, and inspect materials before starting
a job.

**AELIS planning starts disabled.** An operator can enable it during play with
`/aelis true`. The enhanced ME devices and Giant TNT work with either setting.

## Features

- **Large crafting orders.** Choose the normal AE2 quantity field, a signed
  64-bit limit, or arbitrary-precision input for very large requests.
- **Cycle crafting.** AELIS plans supported recipe loops and keeps track of
  starter materials, batches and returned products while the CPU runs the job.
- **Plan review.** Check stored, crafted and missing quantities in a material
  list or an interactive crafting tree. Inspect individual items, fold cycle
  groups, and bookmark missing materials with optional JEI support.
- **Storage performance.** Reuse pattern and container lookups, indexed storage-bus
  slots, and validated import/export routing information.
- **Terminal tools.** Filter duplicate or invalid patterns, select several
  patterns for Cut/Paste, and open item actions from ME screens.
- **Enhanced devices.** Use the pink ME Interface, Import Bus and Export Bus
  with configurable storage and transfer limits.
- **Giant TNT.** Set a rectangular blast area in game and ignite it with flint
  and steel or redstone.

## Requirements and installation

You need Java **21**, Minecraft **1.21.1**, NeoForge **21.1.220+** and
Applied Energistics 2 **19.2.17+**.

1. Install NeoForge and AE2 for Minecraft 1.21.1.
2. Put the Applied Enhancements JAR in the instance's `mods` folder.
3. For multiplayer, install the same JAR on the client and server.
4. Launch the game. To use AELIS planning, follow the steps below.

JEI is optional, with **19.27.0+** supported. JEI **19.70.0.469** requires
NeoForge **21.1.238+**. ExtendedAE, AE2WTLib, AdvancedAE, Data Energistics and
other supported addons are optional as well. Addon updates that change internal
hooks need an in-game compatibility check.

## Enable AELIS

1. Join a world with operator permission and run `/aelis true`.
2. Request an item from your ME terminal as usual and enter the amount.
3. Review the calculated materials, choose an available crafting CPU, and start
   the order.

| Command | What it does |
| --- | --- |
| `/aelis` | Shows the global AELIS setting |
| `/aelis true` | Enables the global AELIS setting |
| `/aelis false` | Disables the global AELIS setting |

If an add-on controls planning per grid, its rule determines which networks can use AELIS. For example, OmniSequence enables AELIS on networks with an online Omni CPU.

Existing AELIS calculations and jobs keep the support they need when you switch
it off. Multiplayer follows the server's setting, which is synchronized to
connected clients.

To keep AELIS enabled after restarting, set `enable_automatic_planner = true`
in the existing `[crafting.aelis]` section of
`config/appliedenhancements-common.toml`. In single-player, you can also use
**Mods → Applied Enhancements → Config**. On a dedicated server, edit the
server's file. Commands change the running setting, and a common config reload
applies the saved value again. Full option details are in the configuration
reference. [Configuration](CONFIGURATION.md)

## Review a crafting plan

With AELIS enabled, its confirmation screen opens while the plan is being
calculated. Its material list stays open after a fallback and shows “AE2 compatibility”.
Orders planned directly by AE2 or an external planner use the original confirmation view.

### Material list and crafting tree

Use **Materials** for the complete quantity summary (right-click any row to locate
it in the tree). Switch to **Craft Tree** to follow recipes in **Graph**, **Outline**,
or three-column **Focus** view (large plans switch to Focus automatically above
`crafting.aelis.tree_focus_auto_threshold`).

- In **Graph** view, drag a card to move it, drag empty space to pan, toggle vertical/horizontal
  layout, hide stock-satisfied leaf branches, jump to the next missing material, or reset manual
  moves and folds.
- Use the mouse wheel or the `−` / `+` controls to zoom. Click the zoom percentage
  to fit the tree in the canvas.
- Click a pink cycle-group heading to fold or expand it. Cycle groups display catalyst
  and carrier roles along with borrowed, retained, and shortfall seed quantities.
- Click a card to select it. Toggle **Details** or widen the window to inspect the item,
  quantity breakdown, upstream consumers, and direct inputs, and click any entry to jump
  to its node.
- Use search and filters to find materials. Press **Enter** in the tree search
  to jump to a match, or **Shift + Enter** to go to the previous one. At low
  zoom the tree shows an overview; click a node to zoom in. Dashed connections
  on the detailed map indicate alternative inputs.
- Click **Fullscreen** for more room. Press **Esc** to return to the confirmation
  screen.

The **cyclic** amount is the part of the total crafted quantity produced through
a recipe loop. Hover over an item to read its full quantities.

The tree can display up to **16,384 distinct materials and 65,536 connections**.
Distinct item variants count separately; ordering more of the same item does not
add nodes. If the tree is incomplete, switch to **Materials** for the complete
quantity summary.

### Missing materials and open confirmations

Missing materials are highlighted. With JEI installed, you can bookmark them
from the plan screen. If Start is disabled because materials are missing, hold
**Shift** to submit a job that waits for those materials. You still need an
available CPU with enough crafting storage and must supply the ingredients.
For each material, the job's total requested external supply, including its
missing amount, must fit within `9223372036854775807`. Split larger shortages
into smaller orders.

Open AELIS confirmation screens reserve finite materials. Other new plans and
extraction requests see the stock left after those reservations. Sources
explicitly recognized as infinite supply stay available.

To use AE2's original confirmation screen, set
`crafting.aelis.enable_plan_screen = false` in the client's common config.
This setting controls the local screen. The server continues to plan and run
jobs according to its AELIS setting. The separate progress display and enhanced
material-preview options start disabled and can be enabled in the config.
[Planning settings](CONFIGURATION.md#planning-and-reservations)

## Pattern and item controls

Pattern Quick Move uses **right-click** by default. Item actions use
**Alt + right-click**. You can change each binding in Minecraft's Controls
screen, and both act within supported GUIs.

Use the pattern terminal's filters to find duplicate or invalid patterns, then
select patterns for Cut/Paste or Quick Move. The server checks your permissions,
the source items and the destination's space before moving them. With JEI
installed, the item menu also offers recipe, search, extraction and give-item
actions. JEI controls permission for its give-item action.

## Enhanced ME devices

Find the **Enhanced ME Interface**, **Enhanced ME Import Bus** and
**Enhanced ME Export Bus** in the AE2 creative tab.
To craft one, place the corresponding AE2 device in the center, Fluix Crystals in the four corners, and Engineering Processors to the left and right. Put Capacity Cards above and below the interface, or Acceleration Cards above and below either bus.

Open **Transfer Intervals** in the left toolbar to set the probe and work intervals for each direction. By default, the device probes every 20 ticks, retries after 1 tick when it moves resources, and returns to probing on the first unsuccessful transfer. Use equal intervals for a fixed rate. Press Enter or leave the field to apply a value.

The enhanced interface has two rows of nine stock configurations. Select **Auto-Pull** in the left toolbar to choose which adjacent machines can supply ME storage. The gear above each configured resource sets its stock amount and its own auto-eject faces. In both selectors the center is the machine's front and the lower right is its back. Select the same face in both to allow both directions. New configurations start with all faces off.

Each device has its own setting under `[enhanced_me]`. The default is
`9223372036854775807` for each interface slot and each bus work cycle. Actual
transfers depend on the connected inventory, its capacity and the ME network.
A bus saves any undelivered remainder and tries to return it to the network
before starting another transfer. The buffer is saved with the bus, including
when you dismantle it. Setup and fault-handling details are in the configuration
reference. [Enhanced ME devices](CONFIGURATION.md#enhanced-me-devices)

## Giant TNT

1. Place TNT in the four corners and center of a crafting table, with AE2 Tiny TNT in the four remaining slots, to craft one Giant TNT. You can also find it in the AE2 creative tab.
2. Place it and right-click any face to open the settings panel.
3. Drag the sliders to set the X, Y and Z edge lengths to **16–80 blocks each**. Closing the panel saves the size. Click **Preview** to see the orange outline update as you drag. It stays visible after closing the panel. Click **Hide Preview** on the same Giant TNT to turn it off. Each player's preview setting is saved separately.
4. Use flint and steel or send a new redstone pulse to start the **four-second fuse**. The block flashes white and emits sparks and smoke. The blast deals no direct damage or knockback to players.

Redstone uses the permissions of the player who saved the settings. Flint and
steel uses the igniter's permissions. That player must stay online in the same
dimension for the fuse to advance. TNT from an older save needs its settings
saved again before use.

The blast clears blocks and container contents within the permitted area.
Entities stay unharmed, and cleared blocks and contents are discarded. It honors
NeoForge explosion cancellation, target filtering and block-break permissions,
and stays within loaded chunks, build height and the world border.

## Developer API

Add Applied Enhancements as a `compileOnly` dependency and install a matching
JAR at runtime. Use the public packages `com.appliedenhancements.api` and
`com.appliedenhancements.api.client` for integrations.

Call `AelisPlannerControlApi.setEnabled(true)` to enable the running integration.
The API guide explains the result of each call while disabled. For crafting
integrations, read live world state on the server thread, handle planning
futures asynchronously, preserve exact metadata when copying plans, and confirm
material ownership when the provider accepts it. Implement the exact execution
API if your CPU needs to execute arbitrary-precision orders. The deprecated
MaxFast facade remains available for existing 1.0.3 Java integrations.
[English integration guide](docs/API_INTEGRATION.md) · [中文接入指南](docs/API_INTEGRATION_ZH.md)

## Building and validation

The default development build uses NeoForge **21.1.248**, AE2 **19.2.18** and
JEI **19.70.0.469**. Use Java 21 and run the following command from the repository
root.

```powershell
.\gradlew.bat clean build apiJavadoc --no-configuration-cache
```

## Large-order and recipe limits

Plans can retain arbitrary-precision quantities through `BigInteger`. Physical
AE inventories, provider dispatch and many addon interfaces use signed 64-bit
counts, so exact execution depends on the CPU and connected integrations.
AELIS handles recipe cycles within its configured size, search and time budgets.
Unsupported branches follow their documented failure or fallback behavior.
Recipe caches last for one planning session, and complex or very large orders
still consume time and memory.

Infinite supply requires an explicitly recognized source, such as a cell marked
with `#appliedenhancements:infinite_storage_cells`, a runtime marker or a
supported cell type. Enable `storage.infinite.enable_listing_limit_bypass` to
use that supply in the integration. [Infinite storage API](docs/API_INTEGRATION.md#3-infinite-storage-markers)

Licensed under [MIT](LICENSE).
