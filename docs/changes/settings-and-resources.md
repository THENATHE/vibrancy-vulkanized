# Settings, config screen and resource packs

v6 had no settings at all: nothing could be tuned or switched off. It also stopped reading resource packs made for 4.x. This record covers the config file, the config screen, settings for two changes v6 makes to the look of the whole game, and the loader for the 4.3.8 light format. The list of options, their names and many of their texts come from The Typhothanian's work in 4.3.8.

- Upstream base: `b71936c5` (v6)
- 4.3.8 release: `b8ea42a3`, called "release" below. 4.3.8 tip: `2429b5dc`, called "tip" below
- Fork commits: `7c90a372`..`0fa20c8c`
- State: complete. Extended when `render-features.md` and `hardware-ray-tracing.md` were merged

Kotlin and Java paths are relative to `src/main/kotlin/` and `src/main/java/`. "New package" is `com/thenathe/vibrancyvulkanized/`, "upstream package" is `net/typho/vibrancy/`.

Written before 0.3.0, when the mod was in Kotlin. The class of a `.kt` file named here is in `src/main/java` now, in the same package. See [java-rewrite.md](java-rewrite.md).

## Added

- **Config file**: `config/vibrancy_vulkanized.json`. Only values the player has chosen are written, so a default that is retuned later reaches everyone who never touched that setting. Unknown keys, and values that cannot be used, stay in the file. A number outside its range is limited in memory and stays as written until that setting is changed. A file that cannot be read is kept as `.broken-1`, `.broken-2` and so on when settings are next saved. Files: new package `config/SettingsStore.kt`.
- **Registry of settings**: one list with id, type, default, range, page and what has to be reloaded. The file, the screen and the reset buttons all come from it. Files: `config/VibrancyOptions.kt`, `config/Setting.kt`.
- **Config screen**: five pages made from the game's own widgets, with a tooltip and a reset button per setting, Reset All, Cancel and Done. Nothing changes until Done. Everything but the tooltips of greyed settings works with the keyboard. No config library is used. Files: `config/screen/VibrancyConfigScreen.kt`, `config/screen/SettingsList.kt`.
- **Ways to open it**: a key, F7 by default, and [Mod Menu](https://github.com/TerraformersMC/ModMenu) if it is installed. Mod Menu is optional. Files: `config/VibrancyConfig.kt`, `config/ModMenuIntegration.kt`.
- **Lower defaults for slow devices**: chosen once at start from the features and limits the device reports, never from its name or the operating system. Files: `config/DeviceTier.kt`.
- **Vanilla Light**: "Leave It Alone" (default) or "Smooth". The choice is stored in `VibrancySettings.vanillaLight`. `ambient/AmbientLight.kt` looks at it and at the master switch every frame, so it shows at once and names no reload. See `ambient-light.md`.
- **Global Illumination**: "Off" (default), "On" or "Ray Traced", with a strength from 25% to 200%. All three can always be chosen. Where rays can't be used the last one reads "Ray Traced (Unavailable)", looks like "On", and its tooltip gives the reason. If no ray tracing was on when the game started, the tooltip asks for a restart. Files: `ambient/TracedIllumination.kt`. See `ambient-light.md`.
- **Hardware Ray Tracing**: off by default, greyed out with the reason in its tooltip when it cannot be used. Turning it on needs a restart if the game was started with it off, which the tooltip says. Files: `config/HardwareRayTracing.kt`. The rendering belongs to `hardware-ray-tracing.md`.
- **Unavailable switches**: a switch that cannot be used says "Unavailable" instead of on or off. Its tooltip gives the reason and the player's own choice, which stays in the file and counts again once it can be used. Before, a saved "on" looked as if ray tracing were running on OpenGL. Files: `config/screen/SettingsList.kt`.
- **Entity Shadow Method**: reserved. Shown greyed out and fixed to shadow maps, so that ray traced entity shadows can be added later without a new option.
- **Block data that v6 lacked**: the 15 dyed candles besides white, which inherit from `candle`, plus `amethyst_cluster`, `crying_obsidian` and `enchanting_table`. Files: `src/main/resources/assets/minecraft/rtx/block_light/`.
- **Tests**: 22 unit tests in `src/test/`, and the client scenario `settings`, which uses the packs in `qa/legacy_pack/` and `resource_packs/glowing_ores/`.

### Adding a setting

1. Add a field to `VibrancySettings`. Its initial value is the default.
2. Add an entry to `VibrancyOptions.all`. The id is both the key in the file and the end of the translation key. Do not rename an id after a release, or the player's value is no longer found.
3. Add `config.vibrancy.<id>` and `config.vibrancy.<id>.tooltip` to `en_us.json`. A unit test reports missing texts.

### Settings and defaults

| Id | Default | Slow devices |
|---|---|---|
| `general.modEnabled` | on | |
| `general.translucentLight` | on | |
| `general.flickerStrength` | 100% | |
| `appearance.vanillaLight` | leave it alone | |
| `appearance.removeFaceShading` | on | |
| `appearance.hideEndFlash` | on | |
| `globalIllumination.mode`, `.strength` | off, 100% | |
| `blockLights.raytraced.enabled`, `.brightness` | on, 100% | |
| `blockLights.raytraced.maxRendered` | 400 | 200 |
| `blockLights.raytraced.updatesPerFrame` | 8 | 4 |
| `blockLights.raytraced.animatedUpdatesPerFrame` | 8 | 2 |
| `blockLights.subtle.enabled`, `.brightness` | on, 100% | |
| `specularReflections.enabled`, `.strength`, `.exponent` | on, 100%, 100% | |
| `skyLights.enabled`, `.brightness` | on, 100% | |
| `skyLights.resolution` | 4096 | 2048 |
| `skyLights.translucentEnabled` | on | |
| `skyLights.onEntities` | on | |
| `skyLights.entityShadowDistance` | 64 blocks | 32 blocks |
| `entityShadows.enabled` | on | |
| `entityShadows.blockEntityShadows` | on | off |
| `entityShadows.hideVanillaShadows` | on | |
| `entityShadows.distance` | 32 blocks | 24 blocks |
| `entityShadows.maxLights` | 24 | 8 |
| `rayTracing.enabled` | off | |
| `rayTracing.maxLights` | 32 | 8 |
| `rayTracing.distance` | 48 blocks | 24 blocks |
| `rayTracing.onlyShadowEdges` | on | |
| `rayTracing.entityShadowMethod` | shadow maps, fixed | |

## Changed

- **Face shading of entities**: v6 removed the game's directional shading from its entity pipelines for good, even with the mod off. The game's pipelines are now untouched. The mod builds a second version of each and picks one per draw, so the setting and the master switch take effect at once. Upstream: `mixin/render/RenderPipelinesMixin.java` at `b71936c5`. New: `mixin/render/PreparedRenderTypeMixin.java`, new package `render/EntityFaceShading.kt`.
- **End flash**: hiding the game's own flash is now a setting. As before, it only applies while sky light draws a flash. Upstream: `mixin/render/LightmapRenderStateExtractorMixin.java`, `SkyLight.kt`. Fault: 15.
- **Light files**: the loader reads both formats, skips blocks that do not exist, accepts `"enabled": false`, and logs a broken file without failing the rest. Upstream: `BlockLightInfoLoader.kt` at `b71936c5`. Faults: 12, 13.
- **Light files for block tags**: tags belong to a world, so these files are applied again whenever tags arrive. Upstream: `Vibrancy.kt`.
- **Renamed textures**: `chain.png` is now `iron_chain.png`. `copper.png` was made for the block that is now `copper_block`, and replaces a different `copper_block.png` because it matches `exposed_copper` and the others. Folder: `assets/minecraft/textures/rtx/material/block/`.
- **Atlas entries** for the bell and the enchanting table book name their folders, which avoids two "Missing sprite" warnings. Files: `assets/vibrancy/atlases/blocks/material.json`, `transmission.json`.
- **Language files**: keys that nothing uses are gone. Ukrainian texts that still fit were kept. New ones are missing there and fall back to English.
- **Glowing ores pack**: `pack.mcmeta` declares formats 15 to 104, and the zip was rebuilt. Its light files are unchanged.
- **Metadata**: Iris is declared incompatible, as in 4.3.8.

### How light files are chosen

A pack higher in the list wins over a lower one. Inside one pack, a v6 file (`rtx/block_light/<block>.json`) wins over a 4.3.8 block file (`rtx/block_lights/by_block/`), which wins over a 4.3.8 tag file (`rtx/block_lights/by_block_tag/`). An old file replaces what is below it. A v6 file is merged with it, as v6 always did.

This differs from 4.3.8 in one way: a tag file in a higher pack wins over a block file in a lower one.

## Adopted from 4.3.8

- **Options and their texts**: adapted, including the switch, strength and exponent of reflections. The exponent is called "Sharpness" and is relative to v6's highlight, so 4.3.8's numbers mean something else. Upstream: `VibrancyConfig.kt` and `src/main/resources/assets/vibrancy/lang/` at `2429b5dc`. Differences: our own file and screen in place of YetAnotherConfigLib, ranges and units that fit the v6 renderer, distances in blocks.
- **Lower defaults for slow devices**: rewritten from the idea. Upstream: `VibrancyConfig.kt` at `2429b5dc`, which looks for names in the OpenGL renderer string.
- **Mod Menu entry**: rewritten. Upstream: `VibrancyModMenuCompat.kt` at `2429b5dc`.
- **Old light format**: rewritten from the behaviour. Upstream: `block/BlockLightInfoLoader.kt` and `block/BlockLightRegistry.kt` at `2429b5dc`. `vibrancy:raytraced_point` is read as `vibrancy:raytraced`. Radius, offset and subtle brightness are limited to what v6 can draw. `flicker` of subtle lights is read and limited to 1. Their `shape` and `offset` are ignored. Files: new package `resources/BlockLightFiles.kt`, `resources/LegacyBlockLight.kt`.
- **Block data**: copied values without `shape` for amethyst cluster, crying obsidian and enchanting table. Upstream: `assets/minecraft/rtx/block_lights/by_block/` at `2429b5dc`. Dyed candles follow `by_block_tag/candles.json` at `b8ea42a3` in giving every candle the same light.

## Removed or deferred

| What | Why |
|---|---|
| Inventory lights | Dropped on purpose by the project owner. Not planned |
| Limit light brightness | No matching control in the v6 shaders |
| Shadow radius, high quality light count | Belong to the 4.3.8 software ray tracer |
| Subtle light distance and culling | Belong to the 4.3.8 subtle light meshes |
| Sky shadow distance and shadow map power | The fork's sky map does not use them |
| Threads | v6 has no thread pool of its own |
| 4.3.8's `config/vibrancy.json` | Neither read nor changed. Several values have another meaning now |
| `textures/rtx/reflections/` in old packs | Not read. v6 uses `rtx/material/`, which holds different data |
| Sable, Flywheel, Create | Planned, not built. No code and no dependency. The light data for Create blocks that upstream made is read again if those blocks exist |

## Optimizations

- **Fewer lights, shadow updates and a smaller sky map on slow devices**: not measured. Effect on the picture: fewer distant lights and softer sky shadows there, none elsewhere.

## Tests

| Run in `qa/runs/` | Setup | Result |
|---|---|---|
| Unit tests | | 35 passed, 22 of them for this area. 52 after merging the rendering features |
| `settings-vk` | Vulkan, RX 9070 XT (RADV), Mod Menu 22.0.0-rc.3 | 11 checks passed |
| `settings-gl` | OpenGL 4.6, same card (radeonsi), Mod Menu | 11 checks passed |
| `settings-all-vk` | Vulkan, all feature scenes, without Mod Menu | 18 checks passed |
| `mg-settings-vk`, `mg-settings-gl` | After merging the rendering features, with Mod Menu | 13 checks passed on each. "Smooth" chosen in the screen reaches the terrain |

Every page was looked at on both backends, as were face shading on, off and with the mod off, the End flash with and without the game's own, and both old format packs.

Not tested: a device that counts as slow, other window sizes and GUI scales, the narrator, languages other than English, 4.x packs made by other people, a multiplayer server that sends its own tags, Create, Windows, macOS, Intel and Nvidia.

## Known risks

- **Integrated graphics on OpenGL** normally get the defaults for fast devices. Only Vulkan drivers report what kind of device they are.
- **Mod off**: block faces between a light and its neighbour are still kept in the terrain mesh. They were invisible in the `master-off` scene, which compares it with terrain built without any lights.
- **Even entity shading** also reaches models drawn in menus and the inventory if they use the same pipelines.
- **Greyed settings** show their reason when the mouse is over them, but cannot be reached with the keyboard.
- **Other mods that replace entity pipelines** may bypass the face shading setting. Those entities then keep the game's shading.
