# Collections Tracker

A **Hypixel SkyBlock collections tracker** for Minecraft **26.2** and **26.3**, available for both **Fabric** and **Forge**.

Press **Backspace** in-game to open the overlay — browse every SkyBlock collection, pick one to track, and configure a HUD that stays on screen showing your progress in real time.

---

## Features

### Interactive Overlay
- **Searchable, category-filtered collection list** with a detail card per collection showing tier badge, current amount vs. next target, and a gradient progress bar
- **Four themes** — Aurora, Ember, Violet, Mint
- **HUD customisation** — scale, opacity, position (draggable preview), toggle individual widgets, persistent or screen-only mode
- **Data & API tab** — connection status, API key entry, profile switcher, co-op mode, poll interval and rate window controls

### Persistent HUD
Tracks and displays — all configurable:
- Progress to next collection tier
- Items / minute rate
- SkyBlock XP / minute
- ETA to next tier
- Remaining items needed
- Next tier's reward unlocks
- Live sparkline graph
- Active profile name

### Smart Data
- Pulls the public Hypixel collection catalog (no key needed) with a bundled snapshot fallback, refreshed every 6 hours
- Player profile data fetched via the Hypixel API with your own key
- **Co-op mode** — sums collection totals across all profile members
- **Demo mode** — simulates live progress so you can try the HUD without an API key

---

## Setup

1. Add your Hypixel API key — press **Backspace**, go to **Data & API**, paste your key, and hit **Save & Sync**
2. Pick a collection from the **Collections** tab
3. The HUD appears automatically — customise it from the **HUD & Layout** tab

> API keys are created at [developer.hypixel.net](https://developer.hypixel.net/). Your key is stored only in your local config and sent only to `api.hypixel.net`.

---

## Compatibility

| Minecraft | Fabric API | Forge |
|---|---|---|
| 26.2 | 0.161.2+26.2 | 26.2-65.1.11 |
| 26.3 | 0.170.0+26.3 | 26.3-66.1.14 |

Install the jar whose filename matches your Minecraft version (e.g. `collectionstracker-fabric-1.0.0+26.3.jar`).

---

## Credits & License

- Collection and profile data from the [Hypixel SkyBlock API](https://api.hypixel.net). Not affiliated with or endorsed by Hypixel Inc. or Mojang Studios.
- Licensed under **CC BY-SA 4.0** — see [CREDITS.md](https://github.com/Speedymr01-org/collections-tracker/blob/main/CREDITS.md).
