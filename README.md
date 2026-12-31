[![Publish to Modrinth and GitHub Releases](https://github.com/Speedymr01-org/collections-tracker/actions/workflows/publish.yml/badge.svg)](https://github.com/Speedymr01-org/collections-tracker/actions/workflows/publish.yml)

# Collections Tracker

A Hypixel SkyBlock **Collections Tracker** mod for **Minecraft 26.2 and 26.3** on both **Fabric** and **Forge** (NeoForge-free). Each Minecraft version has its own Fabric and Forge jar because the client API changed between 26.2 and 26.3.

Press **Backspace** to open the in-game overlay: browse every SkyBlock collection, pick what to track, and tune a persistent HUD that shows your progress to the next tier, ETA, collection rate, SkyBlock XP per minute, the next tier's unlocks, and a live sparkline.

## Features

- **Interactive overlay (Backspace)** on a responsive 560x340 virtual canvas that stays legible at every GUI scale.
  - **Collections tab** - searchable, category-filtered, scrollable list of all SkyBlock collections with a detail card: tier badge, amount / next target, gradient progress bar, Rate, SkyBlock XP / min, ETA to next tier, Remaining, and the next tier's unlocks.
  - **HUD & Layout tab** - compact HUD by default (auto-compacts on small GUI sizes), toggles for enabled / persistent / only-on-SkyBlock / profile line, secondary widgets and Compact HUD, four themes (Aurora, Ember, Violet, Mint), HUD scale and opacity sliders, position reset, and a live draggable preview over a mock in-game backdrop.
  - **Data & Sync tab** - connection status, Refresh now, profile cycler, Co-op total, Demo mode and Live local tracking toggles, API sync interval and rate-window sliders, and catalog source details.
  - **Custom bundled UI font** - Barlow Semi Condensed SemiBold (SIL OFL) replaces the vanilla Minecraft font across the HUD and overlay.
  - **Live local tracking** - collection gains are tracked between API polls from inventory changes and `[Sacks]` / collection chat messages (post-fortune drops, so fortune is already included), layered over the last API total and reconciled every API sync (default 3 minutes).
- **Persistent HUD** - relative-to-screen-edge positioning, scale and opacity that adapt to the window, hides behind open screens unless "Persistent" is on, optional SkyBlock-only visibility, and a compact setup card when no data is loaded yet.
- **Live data via the Hypixel API** - public collection catalog with a bundled snapshot fallback refreshed every 6 hours, and player profiles fetched automatically through Mojang key-pair authentication and the hysky.de Hypixel proxy. Supports personal (your UUID only) or co-op totals (sum of all profile members).
- **Demo mode** - simulates live progress for every collection so you can try the HUD offline.
- **Rate analytics** - rolling history window (30s-10min) computes items/min, SkyBlock XP/min (from tier XP values), remaining items and ETA; history resets when you switch collection, profile or mode.
- **Auto-saving config** at `config/collectionstracker.json`.

## Installation

1. Install the loader matching your Minecraft version:
   - **26.2**: Fabric Loader 0.20.1+ with Fabric API `0.161.2+26.2`, or Forge `26.2-65.1.11`.
   - **26.3**: Fabric Loader 0.20.1+ with Fabric API `0.170.0+26.3`, or Forge `26.3-66.1.14`.
2. Drop the matching jar from `dist/` (for example `collectionstracker-fabric-0.0.7+26.3.jar` or `collectionstracker-forge-0.0.7+26.2.jar`) into your `mods/` folder.
3. Launch the game and press **Backspace**. Profile data loads automatically through Mojang key-pair authentication via the hysky.de proxy, or enable Demo mode to try the HUD offline.

> The mod authenticates with your Minecraft account's Mojang key pair against the hysky.de authentication service, which issues a short-lived token used for profile requests through `api.hypixel.net`. Tokens stay in memory and are never written to disk.

## Building

Requires **JDK 25**. From the repository root:

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

The script locates JDK 25 (via `JAVA_HOME`, the Adoptium install directory, a local `jdk25` folder, or Program Files), builds Fabric and Forge for both Minecraft 26.2 and 26.3, copies the four jars into `dist/`, and lists their output paths. Options:

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1 -Target fabric               # only Fabric
powershell -ExecutionPolicy Bypass -File .\build.ps1 -McVersion 26.3              # only 26.3
powershell -ExecutionPolicy Bypass -File .\build.ps1 -Target forge -Clean         # clean build of Forge
```

Gradle can also be used directly with `-Pmc_version=26.2` or `-Pmc_version=26.3`:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-25.0.5.8-hotspot'
.\gradlew.bat :fabric:build :forge:build -Pmc_version=26.2
.\gradlew.bat :fabric:build :forge:build -Pmc_version=26.3
```

### Project layout

- `common/` - shared Java sources and resources (client controller, catalog, API client, config, engine, HUD renderer, screen, themes, formatters, bundled `collections.json` and icon).
- `versions/<mc_version>/java` - a tiny `McCompat` shim for the client API differences between 26.2 (GLFW key codes, `InputConstants.Type.KEYSYM`) and 26.3 (SDL scancodes, `InputConstants.Type.KEYBOARD`).
- `fabric/` - Fabric entrypoint and Loom build; output in `fabric/build/<mc_version>/libs`.
- `forge/` - Forge `@Mod` entrypoint and ForgeGradle build; output in `forge/build/<mc_version>/libs`.
- Loader projects compile the shared `common/src/main/java`, `common/src/main/resources`, and the selected version's compat shim.

## About Minecraft 26.2 and 26.3

Each jar declares its own Minecraft dependency range (`26.2.x` / `[26.2,26.3)` for 26.2 and `26.3.x` / `[26.3,26.4)` for 26.3), so install the jar whose filename ends with your Minecraft version.

## Data, credits & license

- Collection catalog and profile data come from the public **Hypixel SkyBlock API** (`https://api.hypixel.net`). Key-pair authentication and API proxying are provided by [hysky.de](https://hysky.de) / `api.azureaaron.net`. Not affiliated with or endorsed by Hypixel Inc.
- Not affiliated with or endorsed by Mojang Studios or Microsoft.
- **SkyHanni** and **Skyblocker** were consulted as references for collection semantics and mod integration patterns; no source files were copied.
- Licensed under **CC BY-SA 4.0** - see [LICENSE](LICENSE) and [CREDITS.md](CREDITS.md). Redistributors must keep the license, attribution, and credit "Collections Tracker by Speedymr01 and contributors" with a link to <https://github.com/Speedymr01-org/collections-tracker>.

Source: <https://github.com/Speedymr01-org/collections-tracker>
