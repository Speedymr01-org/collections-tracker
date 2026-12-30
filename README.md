# Collections Tracker

A Hypixel SkyBlock **Collections Tracker** mod for **Minecraft 26.1.2** on both **Fabric** and **Forge** (NeoForge-free, Forge 26.1.2-64.1.9).

Press **Backspace** to open the in-game overlay: browse every SkyBlock collection, pick what to track, and tune a persistent HUD that shows your progress to the next tier, ETA, collection rate, SkyBlock XP per minute, the next tier's unlocks, and a live sparkline.

## Features

- **Interactive overlay (Backspace)** on a responsive 560x340 virtual canvas that stays legible at every GUI scale.
  - **Collections tab** - searchable, category-filtered, scrollable list of all SkyBlock collections with a detail card: tier badge, amount / next target, gradient progress bar, Rate, SkyBlock XP / min, ETA to next tier, Remaining, and the next tier's unlocks.
  - **HUD & Layout tab** - toggles for enabled / persistent / only-on-SkyBlock / profile line and each metric widget, four themes (Aurora, Ember, Violet, Mint), HUD scale and opacity sliders, position reset, and a live draggable preview over a mock in-game backdrop.
  - **Data & API tab** - connection status, Hypixel API key field, Save & Sync / Refresh now, profile cycler, Co-op total and Demo mode toggles, poll interval and rate-window sliders, and catalog source details.
- **Persistent HUD** - relative-to-screen-edge positioning, scale and opacity that adapt to the window, hides behind open screens unless "Persistent" is on, optional SkyBlock-only visibility, and a compact setup card when no data is loaded yet.
- **Live data via the Hypixel API** - public collection catalog (no key) with a bundled snapshot fallback refreshed every 6 hours, and player profiles fetched with your own `API-Key` header. Supports personal (your UUID only) or co-op totals (sum of all profile members).
- **Demo mode** - simulates live progress for every collection so you can try the HUD without an API key.
- **Rate analytics** - rolling history window (30s-10min) computes items/min, SkyBlock XP/min (from tier XP values), remaining items and ETA; history resets when you switch collection, profile or mode.
- **Auto-saving config** at `config/collectionstracker.json`.

## Installation

1. Install **Fabric Loader 0.20.1+** for Minecraft 26.1.2 and **Fabric API 0.155.5+26.1.2**, or **Minecraft Forge 26.1.2-64.1.9**.
2. Drop the matching jar from `fabric/build/libs/` or `forge/build/libs/` into your `mods/` folder.
3. Launch the game, press **Backspace**, open **Data & API**, paste a Hypixel API key from <https://developer.hypixel.net/> (or enable Demo mode), and press **Save & Sync**.

> The key is stored only in your local config file and is sent only to `api.hypixel.net`. You can also use the Hypixel API from inside SkyBlock; the HUD shows a setup card outside supported data states.

## Building

Requires **JDK 25**. From the repository root:

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

The script locates JDK 25 (via `JAVA_HOME`, the Adoptium install directory, a local `jdk25` folder, or Program Files), prints progress, builds both loaders, and lists the output jar paths. Options:

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1 -Target fabric   # only Fabric
powershell -ExecutionPolicy Bypass -File .\build.ps1 -Target forge -Clean
```

Gradle can also be used directly:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-25.0.5.8-hotspot'
.\gradlew.bat :fabric:build :forge:build
```

### Project layout

- `common/` - shared Java sources and resources (client controller, catalog, API client, config, engine, HUD renderer, screen, themes, formatters, bundled `collections.json` and icon).
- `fabric/` - Fabric entrypoint, `fabric.mod.json` template, Loom build.
- `forge/` - Forge `@Mod` entrypoint, `mods.toml`, ForgeGradle build.
- Loader projects compile the shared `common/src/main/java` and `common/src/main/resources` sources directly.

## About Minecraft 26.1.x

The mod targets **Minecraft 26.1.2**, the only 26.1.x release published in Mojang's and Fabric's metadata at the time of writing; 26.1.3 had no published metadata. The loader version ranges are written to accept future 26.1.x patches.

## Data, credits & license

- Collection catalog and profile data come from the public **Hypixel SkyBlock API** (`https://api.hypixel.net`). Not affiliated with or endorsed by Hypixel Inc.
- Not affiliated with or endorsed by Mojang Studios or Microsoft.
- **SkyHanni** and **Skyblocker** were consulted as references for collection semantics and mod integration patterns; no source files were copied.
- Licensed under **CC BY-SA 4.0** - see [LICENSE](LICENSE) and [CREDITS.md](CREDITS.md). Redistributors must keep the license, attribution, and credit "Collections Tracker by Speedymr01 and contributors" with a link to <https://github.com/Speedymr01/collections-tracker>.

Source: <https://github.com/Speedymr01/collections-tracker>
