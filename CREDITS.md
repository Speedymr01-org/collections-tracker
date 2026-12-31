# Credits & Attribution

Collections Tracker is licensed under **CC BY-SA 4.0**. See [LICENSE](LICENSE).

## Upstream data and services

- **Hypixel SkyBlock API** (`https://api.hypixel.net`) - collection names, tier
  thresholds, tier rewards, and player profile collection totals. Collections
  Tracker queries the public Hypixel API at runtime and bundles a snapshot of
  the public `/v2/resources/skyblock/collections` catalogue (version
  `0.28.0.15`, fetched 2026-12-30). Hypixel SkyBlock is a game mode of Hypixel;
  all SkyBlock names, items, and reward text remain the property of Hypixel
  Inc. This project is not affiliated with or endorsed by Hypixel Inc.
- **Mojang Studios / Microsoft** - Minecraft. This project is not affiliated
  with or endorsed by Mojang Studios or Microsoft.

## Community references

The following open-source projects were consulted as references for Hypixel
SkyBlock collection semantics and mod integration patterns. No source files
were copied from them; the implementation is original and any derived data is
attributed here:

- **SkyHanni** (SkyHanniStudios, LGPL-2.1) - collection inventory and API
  semantics reference.
- **Skyblocker** (SkyblockerMod, LGPL-3.0) - collection tier lookup and
  profile collection handling reference.

## Bundled assets

- The mod icon (`assets/collectionstracker/icon.png`) was created for this
  project and is licensed under CC BY-SA 4.0.
- The bundled UI typeface **Barlow Semi Condensed SemiBold**
  (`assets/collectionstracker/font/BarlowSemiCondensed-SemiBold.ttf`, drawn via
  `assets/collectionstracker/font/ui.json`) is by Jeremy Tribby, distributed
  under the **SIL Open Font License 1.1**. The license text ships alongside the
  font in `assets/collectionstracker/font/OFL.txt`.
- The bundled collection catalogue
  (`assets/collectionstracker/collections.json`) is a snapshot of public data
  returned by the Hypixel API and is included under the attribution above.

## Attribution notice for redistributors

If you redistribute or adapt Collections Tracker, keep this file and LICENSE
with the work, credit "Collections Tracker by Speedymr01 and contributors",
link to <https://github.com/Speedymr01-org/collections-tracker>, and license your
adaptations under CC BY-SA 4.0.
