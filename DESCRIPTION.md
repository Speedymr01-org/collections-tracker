# Collections Tracker

A **Hypixel SkyBlock collections tracker** for Minecraft **26.2** and **26.3**, available for both **Fabric** and **Forge**.

Press **Backspace** in-game to open the overlay — browse every SkyBlock collection, pick one to track, and configure a HUD that stays on screen showing your progress in real time.

---

## Features

### Interactive Overlay
- **Searchable, category-filtered collection list** with a detail card per collection showing tier badge, current amount vs. next target, and a gradient progress bar
- **Four themes** — Aurora, Ember, Violet, Mint
- **HUD customisation** — scale, opacity, position (draggable preview), toggle individual widgets, persistent or screen-only mode
- **Data & Sync tab** — connection status, Refresh now, profile switcher, co-op mode, live local tracking toggle, API sync interval and rate window controls
- **Compact HUD with custom bundled font** — Barlow Semi Condensed SemiBold (SIL OFL) instead of the vanilla Minecraft font; auto-compacts on small resolutions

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
- Pulls the public Hypixel collection catalog with a bundled snapshot fallback, refreshed every 6 hours
- Player profile data fetched automatically via Mojang key-pair authentication and the hysky.de Hypixel proxy
- **Co-op mode** — sums collection totals across all profile members
- **Live local tracking** — inventory and `[Sacks]` / collection chat gains are counted between API polls (post-fortune drops already include fortune) and reconciled with each API sync
- **Demo mode** — simulates live progress so you can try the HUD offline

---

## Setup

1. Launch the game — profile data loads automatically through Mojang key-pair authentication via the hysky.de proxy (tokens stay in memory only)
2. Press **Backspace** and pick a collection from the **Collections** tab
3. The HUD appears automatically — customise it from the **HUD & Layout** tab, or enable Demo mode in **Data & Sync** to try it offline

---

## Compatibility

| Minecraft | Fabric API | Forge |
|---|---|---|
| 26.2 | 0.161.2+26.2 | 26.2-65.1.11 |
| 26.3 | 0.170.0+26.3 | 26.3-66.1.14 |

Install the jar whose filename matches your Minecraft version (e.g. `collectionstracker-fabric-0.1.0+26.3.jar`).

---

## Credits & License

- Collection and profile data from the [Hypixel SkyBlock API](https://api.hypixel.net). Not affiliated with or endorsed by Hypixel Inc. or Mojang Studios.
- Licensed under **CC BY-SA 4.0** — see [CREDITS.md](https://github.com/Speedymr01-org/collections-tracker/blob/main/CREDITS.md).
