# Collections Tracker — Session Pickup Notes

## Project Overview
- **Project Path:** `C:\Users\Matthew\OneDrive\Programming\mc-mods\collections-tracker`
- **Goal:** Ship Collections Tracker for Minecraft 26.2 and 26.3 (Fabric + Forge) — 6 jars total
- **Target Repository:** `Speedymr01/collections-tracker` on `origin/main`
- **Previous Version Dropped:** 26.1.2

## Working Tree Status
- **Modified (uncommitted):** `build.gradle`, `gradle.properties`, `fabric/build.gradle`, `forge/build.gradle`, `build.ps1`, `README.md`, `common/.../fabric.mod.json`, `common/.../META-INF/mods.toml`, `CollectionTrackerClient.java`, `HudRenderer.java`, `TrackerScreen.java`
- **New Files:** `versions/26.2/java/.../compat/McCompat.java`, `versions/26.3/java/.../compat/McCompat.java`

### Build Status
- Fabric 26.2 and 26.3: **SUCCESS** — `./gradlew :fabric:build -Pmc_version=26.2` and `-Pmc_version=26.3` both pass
- Forge 26.2 / 26.3: **PENDING** — Mavenizer cache misses worked around via prefetch; 2 libraries remain missing (see Forge section)
- **Last Commit:** `d553534` on `origin/main` (26.1.2 only). Working tree is dirty with 26.2/26.3 changes — commit pending.

## What was changed (code)
- `CollectionTrackerClient.java`: `OPEN_KEY` now uses `McCompat.keyboardType()` + `InputConstants.KEY_BACKSPACE` (no `GLFW`/`Type.KEYSYM`). Screen open uses `McCompat.screen(minecraft)` / `McCompat.setScreen(...)`.
- `HudRenderer.java`: `minecraft.options.hideGui` → `McCompat.isHudHidden(minecraft)`; `minecraft.screen != null` → `McCompat.screen(minecraft) != null`.
- `TrackerScreen.java`: removed `org.lwjgl.glfw.GLFW`; `GLFW.GLFW_KEY_ENTER/KP_ENTER/BACKSPACE` → `InputConstants.KEY_RETURN/KEY_NUMPADENTER/KEY_BACKSPACE`.
- `versions/<mc>/java/.../compat/McCompat.java` per-version:
  - 26.2: `keyboardType()` = `Type.KEYSYM` (GLFW key codes).
  - 26.3: `keyboardType()` = `Type.KEYBOARD` (SDL scancodes).
  - Both: `screen(mc)` → `mc.gui.screen()`, `setScreen`, `isHudHidden` → `mc.gui.hud.isHidden()`.
- `gradle.properties`: default `mc_version=26.2`; removed per-version Forge props (moved to root `build.gradle`).
- Root `build.gradle`: `mcTargets` map for 26.2/26.3 with Fabric API version, Forge version/spec, MC range, eventbus version; validates `-Pmc_version`.
- `fabric/build.gradle` + `forge/build.gradle`: per-version `build/` dirs (`build/26.2`, `build/26.3`), `processResources` expands placeholder templates (`${minecraft_version_range}`, `${forge_spec_version}`, etc.), jar version = `1.0.0+<mc_version>`.
- `build.ps1`: builds fabric+forge for 26.2+26.3, copies non-sources jars to `dist/`, finds JDK 25, `--stop` + remove build dirs on `-Clean`.

## Version matrix
| MC | Fabric API | Forge | Forge spec | eventbus | Fabric MC range | Forge MC range |
|---|---|---|---|---|---|---|
| 26.2 | 0.161.2+26.2 | 26.2-65.1.11 | 65 | 7.0.5 | `26.2.x` | `[26.2,26.3)` |
| 26.3 | 0.170.0+26.3 | 26.3-66.1.14 | 66 | 7.0.6 | `26.3.x` | `[26.3,26.4)` |

Fabric loader `0.20.1`, Fabric loom `1.20.2`, ForgeGradle `[7.0.17,8)`, Java 25.

## Remaining work (in order)

### 1. Fix Forge mavenizer missing libs (prefetch into cache)
Mavenizer cache root: `C:\Users\Matthew\.gradle\caches\minecraftforge\forgegradle\mavenizer\caches\maven\forge\`  
`config.json` per version lists `libraries`. Missing jars reported:
- 26.2: `com.google.guava:guava:33.6.0-jre`
- 26.3: `org.jspecify:jspecify:1.0.1`, `com.google.guava:guava:33.6.0-jre`

Download them into `.../mavenizer/caches/maven/com/google/guava/guava/33.6.0-jre/guava-33.6.0-jre.jar` (+ `.sha1`, `.pom`) and `.../org/jspecify/jspecify/1.0.1/` from Maven Central (`https://repo1.maven.org/maven2/...`) or Forge maven (`https://maven.minecraftforge.net/...`). Then run Forge builds.

### 2. Build Forge 26.2 + 26.3
```powershell
$env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-25.0.5.8-hotspot'
# stop daemons + clean stale build dirs first (OneDrive file locks)
.\gradlew.bat --stop
Remove-Item -Recurse -Force forge\build -ErrorAction SilentlyContinue
.\gradlew.bat :forge:build -Pmc_version=26.2 --console=plain --no-watch-fs
.\gradlew.bat :forge:build -Pmc_version=26.3 --console=plain --no-watch-fs
```
Expected outputs: `forge/build/26.2/libs/collectionstracker-forge-1.0.0+26.2.jar` and `forge/build/26.3/libs/collectionstracker-forge-1.0.0+26.3.jar`.

### 3. Build everything via build.ps1 (once Forge works)
```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
```
Produces 6 jars in `dist/`:
- `collectionstracker-fabric-1.0.0+26.2.jar`
- `collectionstracker-fabric-1.0.0+26.3.jar`
- `collectionstracker-forge-1.0.0+26.2.jar`
- `collectionstracker-forge-1.0.0+26.3.jar`

### 4. Install jars into Modrinth test profiles
Profile mods folders:
- Fabric: `C:\Users\Matthew\AppData\Roaming\ModrinthApp\profiles\SB testing fabric\mods`
- Forge: `C:\Users\Matthew\AppData\Roaming\ModrinthApp\profiles\SB testing forge\mods`

Copy matching jar + correct Fabric API per version:
- Fabric 26.2 profile: `collectionstracker-fabric-1.0.0+26.2.jar` + `fabric-api-0.161.2+26.2.jar` (profile MC must be 26.2).
- Fabric 26.3 profile: `collectionstracker-fabric-1.0.0+26.3.jar` + `fabric-api-0.170.0+26.3.jar` (profile MC must be 26.3).
- Forge profiles: matching forge jar + Forge `26.2-65.1.11` / `26.3-66.1.14`.

> WARNING: `SB testing fabric` currently has `fabric-api-0.161.2+26.2.jar` but is on MC 26.2 while old 26.1.2 tracker jars were installed — version mix was broken. Once versioned jars exist, install matching pairs. Do not copy 26.3 jars into a 26.1.2/26.2 profile.

### 5. Decide: player API key vs keyless tracking (user asked)
Current mod still uses manual Hypixel API key (`config/collectionstracker.json`, `API-Key` header to `api.hypixel.net/v2/skyblock/profiles?uuid=`). Catalog endpoint `/v2/resources/skyblock/collections` is keyless.
- SkyHanni / Skyblocker **do not** use player API keys directly. Skyblocker uses its own `ApiAuthentication` token + Hypixel proxy `https://hysky.de/api/hypixel/v2/` with `Hysky-Authorization: Bearer`.
- Hypixel docs (`developer.hypixel.net`) say keys can no longer be created in-game; "mods will need to update to no longer use player keys."
- **Decision pending:** keep manual key (simplest, already works) or add keyless in-game collection tracking via public SkyBlock APIs (inventory opens, chat events, etc.). Ask user before implementing.

### 6. Update README/CREDITS/metadata (README already done)
- README updated for 26.2/26.3. `CREDITS.md` and `LICENSE` exist (CC BY-SA 4.0) — verify they still reference correctly.
- `common/.../fabric.mod.json` and `META-INF/mods.toml` use Gradle placeholders expanded at build time — already wired.

### 7. Commit + push to origin/main
```powershell
git status
git add -A
git commit -m "Collections Tracker 1.0.0 for Fabric and Forge (Minecraft 26.2 and 26.3)"
git push origin main
```
Check working tree is clean after push. Last commit was `d553534`.

## Useful commands
```powershell
# fabric builds (already pass)
$env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-25.0.5.8-hotspot'
.\gradlew.bat :fabric:build -Pmc_version=26.2 --console=plain --no-watch-fs
.\gradlew.bat :fabric:build -Pmc_version=26.3 --console=plain --no-watch-fs

# forge builds (pending)
.\gradlew.bat :forge:build -Pmc_version=26.2 --console=plain --no-watch-fs
.\gradlew.bat :forge:build -Pmc_version=26.3 --console=plain --no-watch-fs

# full build
powershell -ExecutionPolicy Bypass -File .\build.ps1

# clean everything (OneDrive lock-safe)
.\gradlew.bat --stop
Remove-Item -Recurse -Force build, common\build, fabric\build, forge\build, dist -ErrorAction SilentlyContinue
```

## Key files
- `build.gradle` — root, version matrix + `mc_version` validation
- `gradle.properties` — `mc_version=26.2` default, fabric loader/loom versions
- `versions/26.2|26.3/java/.../compat/McCompat.java` — per-version client API shim
- `common/src/main/java/dev/speedymr/collectionstracker/` — shared logic (catalog, API client, engine, HUD, screen, config)
- `fabric/build.gradle`, `forge/build.gradle` — per-loader builds
- `build.ps1` — orchestrated multi-version build → `dist/`
- `continue.md` — this file

## Notes / gotchas
- Gradle daemon holds Windows/OneDrive file locks: always `.\gradlew.bat --stop` before deleting `build/` dirs; redirect output to `%TEMP%\opencode\*.log` and read tail (piping can hang).
- Forge maven server `maven.minecraftforge.net` is slow (~20–40 s/request); the Java downloader timeouts. Prefetch artifacts manually into the mavenizer cache (done for userdev/universal/sources/mcp_config for 26.2+26.3; only guava/jspecify jars remain).
- Fabric API JARs are fat jars with nested API jars in `META-INF/jars/`; `KeyMappingHelper`, `HudElementRegistry`, `ClientTickEvents` signatures identical across 26.2/26.3 — no entrypoint changes needed.
- Forge events (`AddGuiOverlayLayersEvent`, `ForgeLayeredDraw.CHAT_OVERLAY`, `RegisterKeyMappingsEvent`, `TickEvent.ClientTickEvent.Post`) identical across versions — no entrypoint changes needed.
- `eventbus-validator` annotation processor: 7.0.5 for 26.2, 7.0.6 for 26.3 (already in `build.gradle` map).
- JDK 25 at `C:\Program Files\Eclipse Adoptium\jdk-25.0.5.8-hotspot`; `build.ps1` auto-detects it.
