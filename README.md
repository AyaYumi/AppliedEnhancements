# Applied Enhancements

<p align="center">
  <img src="artwork/project-logo-ae-text.png" alt="Applied Enhancements" width="720">
</p>

[中文](README_ZH.md) · [API documentation](docs/API_INTEGRATION.md) · [Configuration](CONFIGURATION.md)

Applied Enhancements **1.2.0** enhances AE2 crafting, storage access and pattern
terminals for Minecraft 1.21.1 / NeoForge. It provides exact planning, cycle-aware
CPU execution, shared batch extraction/ownership transactions and terminal tools.

**AE2 stays native by default.** The AE2 patches in the table require the startup
master switch `crafting.aelis.enable_automatic_planner = true`, including cache
optimizations, terminal tools and integrations called explicitly by an addon.

## Features

| Area | Behavior |
| --- | --- |
| Crafting orders | Native, long and BigInteger quantity input; submission continues through the host confirmation menu |
| AELIS | Session-local planner, exact material/byte metadata, cycle solving and safe supported fallback |
| Plan review | Compact AELIS screen, exact material columns, cyclic quantities, filters/search, optional JEI bookmarks and a compact recipe dependency tree with draggable nodes |
| Cycle execution | One protected inventory view for initial/batch extraction, phase limits, rollback and pending returns |
| Manual confirmation | Finite stock reservations across open confirmations; explicitly infinite sources remain available |
| Storage | Pattern/container caches, storage-bus candidate index and validated import/export slot hints |
| Infinite cells | Explicit tags/runtime markers/current compatible cells, no inference from a huge finite count |
| Pattern terminals | Duplicate/invalid filters, selection, atomic Cut/Paste and Quick Move integration |
| Item actions | AE network context menu plus optional JEI recipe/search/extract/give integration |
| Logging | No planning traces or startup configuration dumps; repeated faults are limited per category and globally by severity |

Giant TNT is available without AELIS via `/give @s appliedenhancements:giant_tnt`.
Place it, right-click its base, and save the X, Y and Z edge lengths (16–80 blocks each) in the AE2-style panel.
After saving, use flint and steel or send a new redstone pulse to light the four-second fuse.
The blast clears breakable blocks in a centered cuboid within loaded chunks, build height and the world border.
It does not damage entities or drop blocks or container contents.

The standalone **Enhanced ME Interface**, **Enhanced ME Import Bus**, and **Enhanced ME Export Bus** are in the AE2 creative tab and don't require AELIS. Each has its own limit in [`[enhanced_me]`](CONFIGURATION.md#enhanced-me-devices), defaulting to `9223372036854775807`.

## Requirements and installation

Java 21, Minecraft 1.21.1, NeoForge 21.1.220+ and AE2 19.2.17+ are required.
The default development build uses NeoForge 21.1.248, AE2 19.2.18 and
JEI 19.70.0.469 (beta). JEI remains optional, with 19.27.0+ supported;
JEI 19.70.0.469 itself requires NeoForge 21.1.238+. ExtendedAE, AE2WTLib,
AdvancedAE, Data Energistics and other integrations remain optional. New addon
versions need runtime verification when they change internal hooks.

Install `appliedenhancements-1.2.0.jar` in the `mods` directory on both the
client and server. Use the same master-switch setting and restart both.
Enabled peers require mod payload protocol `12`; off peers register no mod
channels, so mixed modes cannot connect. Addons use the separate public API;
this mod is not embedded in their JARs.

## Configuration and use

Edit `[crafting.aelis]` in each instance's `config/appliedenhancements-common.toml`.
With `enable_automatic_planner = false` (the default), this mod applies no
Mixins or accessors and registers no payloads: AE2 uses its own planning, CPU
saves, storage, screens and wire format. Config reload cannot switch modes.
**Finish or cancel active AELIS jobs before turning it off**; the switch does
not convert running jobs or rewrite CPU data.

Once the master is on, progress display and enhanced material preview default
off, while cache/storage optimizations default on. The order mode changes input
range, not planner selection; submissions still go through the host confirmation
menu. See the [configuration and impact inventory](CONFIGURATION.md).

Pattern Quick Move defaults to right-click; item actions default to Alt +
right-click. Both are GUI-only, independently configurable NeoForge key bindings.
Server movement/extraction revalidates permissions, source items and destination
capacity. JEI give actions retain JEI's synchronized cheat permissions.

When enabled and the layout is usable, the AELIS plan screen shows its waiting
view as soon as confirmation opens and while replanning. AELIS results stay in
that view; native AE2 and external results switch to the original confirmation
view without added planner labels.
Missing materials are highlighted and can be bookmarked through JEI. Hold Shift
when Start is disabled to submit a waiting-input order; an available CPU with enough
storage is still required. This does not create missing ingredients or bypass
server submission checks. When the master is on, the AELIS plan screen defaults
on; set `crafting.aelis.enable_plan_screen = false` in the client's common configuration to
keep AE2's original confirmation view.

Switch between Materials and Craft Tree to inspect the plan. The tree supports
search, zoom, dragging, folding and fullscreen. Use Materials for the full
summary if the tree is truncated. See [planning settings](CONFIGURATION.md#planning-and-reservations)
for details.

Infinite supply requires an explicit marker such as the
`#appliedenhancements:infinite_storage_cells` item tag or InfiniteStorageCellMarker.
Finite long counts and large disks are not themselves infinite supply.

## Developer API

[English integration](docs/API_INTEGRATION.md) · [中文接入](docs/API_INTEGRATION_ZH.md)

Public packages are `com.appliedenhancements.api` and `api.client`. Use compileOnly
with a matching separate JAR. Public types and pure metadata queries remain
available with the master off; a direct planner, exact service or terminal API
call cannot switch native AE2 into enhanced mode. With integration enabled,
acquire live state on the server thread; wait for planner futures asynchronously.
Keep exact metadata when copying plans, determine your CPU's actual execution
capability, and confirm durable ownership once.
Internal runtime/Mixin/packet classes are not addon entry points. The deprecated
MaxFast facade remains for existing 1.0.3 Java integrations.

## Building and validation

```powershell
.\gradlew.bat clean build apiJavadoc --no-configuration-cache
```

## Known limits

Plans and logical quantities can use BigInteger; AE inventories, provider dispatch
and many optional-mod boundaries remain long. Admission to a CPU does not prove
exact execution. Unsupported dynamic/cyclic branches preserve their documented
failure/fallback boundary. AELIS caches are per planning session, not persistent
global recipe graphs. Valid huge quantities still require time and memory.

Licensed under [MIT](LICENSE).
