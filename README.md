# Stillmap

**Stillmap** is a lightweight, client-side Fabric mod for **Minecraft 26.1** that turns terrain previously cached by the [Bobby](https://github.com/Johni0702/bobby) mod—or captured on demand from a multiplayer server—into a **frozen, fixed-terrain singleplayer world**.

You can explore all of your saved terrain freely in singleplayer, while Stillmap guarantees that Minecraft never generates new terrain and never creates new `.mca` region files outside of the saved data.

---

## Toolchain & Versions

| Component | Version / Details |
| :--- | :--- |
| **Minecraft** | `26.1` (first unobfuscated release; uses Mojang's official names directly—no Yarn/intermediary remapping) |
| **Java** | **Java 25** (`release = 25`) |
| **Fabric Loader** | `0.20.1` (latest stable) |
| **Fabric API** | `0.145.1+26.1` (only required runtime dependency) |
| **Fabric Loom** | `1.19.6` (`net.fabricmc.fabric-loom`, unobfuscated plugin) |
| **Gradle** | `9.8.2` |
| **Environment** | Client-side only (`"environment": "client"`); remote servers do **not** need Stillmap installed |

---

## Installation & Building

### Installing
1. Install **Java 25** and **Fabric Loader 0.20.1+** for **Minecraft 26.1**.
2. Place **Fabric API (`0.145.1+26.1` or newer for 26.1)** and the built `stillmap-1.0.0.jar` into your `.minecraft/mods/` folder.
3. Launch Minecraft 26.1. No server-side installation is required.

### Building from Source
Requires **JDK 25** on `JAVA_HOME`:
```bash
./gradlew build
```
- Built mod JAR: `build/libs/stillmap-1.0.0.jar`
- Run unit tests only: `./gradlew test`

---

## How Frozen-Terrain Mode Works

When Stillmap creates a frozen singleplayer world, it writes a marker file (`stillmap_frozen.json`) inside that world's save folder (`saves/<world>/`). Normal singleplayer worlds without this marker are completely unaffected.

When a frozen world starts, `FrozenWorldManager` scans the existing Anvil headers (`region/`, `DIM-1/region/`, `DIM1/region/`, and `dimensions/<ns>/<path>/region/`) **before** Minecraft opens any chunk storage, building an immutable `FrozenChunkIndex` of every saved chunk and every saved region file.

Four defense-in-depth hooks enforce the frozen boundary:
1. **Worldgen blocking (`ChunkStepMixin`)**: Intercepts `ChunkStep.apply(...)` for every unsaved chunk and skips all world generation stages (`STRUCTURE_STARTS`, `STRUCTURE_REFERENCES`, `BIOMES`, `NOISE`, `SURFACE`, `CARVERS`, `FEATURES`, `SPAWN`). Saved chunks load normally with their blocks, biomes, lighting, block entities, entities, and tile ticks intact.
2. **Unsaved-area behavior (configurable)**:
   - **`empty_void` (default)**: Unsaved chunks load in memory as completely empty air (void) and are never saved to disk.
   - **`safe_barrier`**: Unsaved chunks immediately bordering any saved chunk (8-connected, sealing diagonal corners) are populated in memory with invisible `minecraft:barrier` blocks so you cannot walk or fly out into the void. Chunks further away stay empty air. Neither barrier nor void chunks are ever saved to disk.
3. **Zero new `.mca` files (`RegionFileStorageMixin` + `IOWorkerMixin` + `ChunkMapMixin`)**:
   - Vanilla Minecraft's `RegionFileStorage.getRegionFile()` creates a new 8 KiB `r.x.z.mca` file even on a **read** or `scanChunk` for a missing region. `RegionFileStorageMixin` intercepts `read`, `scanChunk`, and `write` before `getRegionFile` is reached, returning `null` / cancelling whenever a region is not in `FrozenChunkIndex`. This guards `region/`, `poi/`, and `entities/` alike.
   - `ChunkMapMixin` and `IOWorkerMixin` prevent autosaves and chunk unloads from queueing writes for unsaved chunks (and, when `allowEditingSavedChunks` is `false`, keep even saved chunks strictly read-only on disk).
   - Path-scoping (`FrozenWorldSession.ownsPath`) guarantees that Bobby's own `.bobby` I/O worker is never interfered with.
4. **Safe initial spawn (`MinecraftServerMixin`)**: Intercepts `MinecraftServer.setInitialSpawn` to place your spawn point on top of a real saved chunk (even if your saved island is thousands of blocks away from `0, 0`), preventing vanilla from attempting to search/generate terrain around the origin.

---

## Selecting & Opening a Bobby World

Bobby stores cached multiplayer terrain in `<gameDir>/.bobby/` using the layout:
```text
.bobby/
  <serverName>/
    <seedHash>/
      <dimensionNamespace>/        (e.g. minecraft)
        <dimensionPath>/           (e.g. overworld, the_nether, the_end)
          r.<rx>.<rz>.mca
          [worlds.meta & <id>/r.*.*.mca for Bobby dynamicMultiWorld]
```

### Opening a Cached World
1. Click **Singleplayer**, then click the **Stillmap** button in the top-right corner (or press **`F7`** anywhere, or run `/stillmap menu`).
2. Browse all discovered Bobby caches (`[Bobby]`) and Stillmap captures (`[Captured]`). Each row displays:
   - World/server name and type badge
   - Saved chunk count, region file count, disk size, and dimensions
   - Last modified date (plus captured source count & latest source label for captures)
3. Select a world and click **Open Frozen World** (or double-click it).
4. Stillmap **copies** the `.mca` files into a brand-new folder under `saves/` (appending `(2)`, `(3)`, etc. on name collisions) and creates `stillmap_frozen.json`. **The original `.bobby` cache is never modified or deleted.**

---

## Capturing Custom Server Maps (Hypixel SkyBlock Workflow)

You can capture loaded server terrain on demand at any time—even without Bobby installed:

### Via Keybind or UI
1. Join a server and walk/fly around so the chunks you want are loaded by your client.
2. Press **`F8`** (rebindable in **Options → Controls → Key Binds → Stillmap**) or run `/stillmap capture`.
3. Fill in:
   - **World Name**: Use the **same** World Name (e.g. `Hypixel SkyBlock`) across multiple sub-servers or island instances to merge them into one combined frozen world.
   - **Source / Instance Label**: Label each sub-server/island (e.g. `Hub - hub 3`, `Private Island`, `Dungeon Hub`).
   - **Duplicate Chunks**: Choose **Prefer Latest (Overwrite)** or **Keep Existing**.
   - **Skip Pure-Air Chunks**: Enabled by default so sparse SkyBlock islands stay compact without saving surrounding void.
4. Click **Capture & Merge**.

### Via Client Commands
- `/stillmap menu` — Open the Bobby & Captured Worlds browser.
- `/stillmap where` — Print all imported dimensions, bounding boxes, and island clusters with clickable `[Teleport]` links (also printed automatically when joining a frozen world).
- `/stillmap capture` — Open the capture dialog.
- `/stillmap capture "<World Name>" <Source Label>` — Capture immediately and merge into `<World Name>` with `<Source Label>`, e.g.:
  ```text
  /stillmap capture "Hypixel SkyBlock" Island A - hub 3
  ```
- `/stillmap status` — Print frozen-world diagnostics (saved chunk/region counts, unsaved mode, blocked generations/writes/region opens) and imported terrain coordinates.

### Managing Captured Worlds
In the **Stillmap** browser (`F7` or Singleplayer → **Stillmap**):
- **Capture / Merge**: Re-save/merge your currently loaded server chunks directly into the selected captured world.
- **Rename**: Rename a Stillmap-captured world cleanly.
- **Delete**: Two-click confirmed delete for Stillmap-captured worlds (original `[Bobby]` caches are protected from rename/delete).

Because captures are stored in the exact `.bobby/<worldName>/<seedHash>/<ns>/<dim>/r.x.z.mca` layout (plus `stillmap_capture.json`), sparse islands at arbitrarily far coordinates only create `.mca` files for the regions that actually contain blocks—no intermediate regions are ever created.

---

## Configuration

Stored at `<gameDir>/config/stillmap.json` (and editable in-game via **Stillmap → Settings**):

```json
{
  "unsavedAreaBehavior": "empty_void",
  "bobbyDirectoryPath": "",
  "defaultMergePolicy": "prefer_latest",
  "allowEditingSavedChunks": false,
  "defaultCaptureKeyCode": 297,
  "defaultBrowserKeyCode": 296,
  "disableMobSpawningInFrozenWorlds": true,
  "freezeTicksInFrozenWorlds": true,
  "verboseChunkLogging": false
}
```

- `unsavedAreaBehavior`: `"empty_void"` or `"safe_barrier"`.
- `bobbyDirectoryPath`: Blank uses `<gameDir>/.bobby`; set a custom relative or absolute path if desired.
- `defaultMergePolicy`: `"prefer_latest"` or `"keep_existing"`.
- `allowEditingSavedChunks`: `false` (strictly read-only frozen snapshot) or `true` (allows persisting edits strictly inside already-saved chunks while still forbidding unsaved chunks and new `.mca` files).
- `disableMobSpawningInFrozenWorlds`: `true` by default; disables mob/monster/patrol/phantom/trader/warden spawning and raids when opening a frozen world.
- `freezeTicksInFrozenWorlds`: `true` by default; automatically enables `/tick freeze` when opening a frozen world (use `/tick unfreeze` anytime to resume).
- `verboseChunkLogging`: Logs every individual skipped chunk/write at `INFO` when `true` (otherwise logs periodic summaries at `INFO` and per-chunk details at `DEBUG`).

---

## Known Limitations & Minecraft 26.1 Notes

1. **Client-side capture limitations**: Servers only send chunks within your server render distance, and remote servers typically do not send private block-entity internals (such as chest contents until opened) or server-only entity/tick data. Captured maps faithfully preserve all block states, biomes, light data, heightmaps, and client-known block entity NBT (signs, banners, skulls, beacons, etc.).
2. **Coordinate overlap across sub-servers**: When merging multiple Hypixel SkyBlock islands or sub-servers into one world name, islands that occupy **different** `(x, z)` chunk coordinates combine seamlessly without generating intermediate terrain. If two distinct sub-servers reuse the exact same `(x, z)` coordinates (e.g. both centered around `0, 0`), the selected `MergeConflictPolicy` determines whether the latest capture replaces or keeps the earlier one (there is currently no coordinate-offset shifting UI).
3. **Bobby cache version mismatches**: Bobby caches recorded on older Minecraft versions (pre-26.1) have older `DataVersion` tags. Minecraft's built-in `DataFixerUpper` upgrades chunks on load when opened in singleplayer, though very old or partially corrupt Bobby chunks may lose certain version-specific block-entity fields or be skipped safely with a log warning.
4. **In-game runtime verification**: The project compiles cleanly against the official Minecraft 26.1 unobfuscated JAR, Fabric Loader `0.20.1`, Fabric API `0.145.1+26.1`, and Java 25, and all unit tests pass (`./gradlew build`). Interactive in-game rendering (e.g. `SelectWorldScreen` button positioning across custom GUI scales, `GuiGraphicsExtractor` text layout, and live integrated-server chunk lighting edge cases at saved/void borders) should be verified in a real Minecraft 26.1 client session.
5. **Entities & tile ticks near boundaries**: Entities and scheduled block/fluid ticks inside saved chunks run normally. If water flows or an entity moves into an adjacent unsaved chunk, that neighbor resolves to an ephemeral in-memory empty or barrier `LevelChunk` without running worldgen or writing any `.mca` file—however, if an entity wanders into an unsaved chunk and the chunk unloads, that entity will not be persisted to disk (since `entities/` region creation is also blocked for unsaved regions).
