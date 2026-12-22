# Upstream comparison: v6 and 4.3.8

This document compares the two upstream versions of Vibrancy that this fork is built from. It describes upstream's code as it stood when the fork began, not what the fork does now. For the fork's own changes see [CHANGES-FROM-UPSTREAM.md](CHANGES-FROM-UPSTREAM.md).

Everything here comes from reading the source, the released jar and its bytecode. Nothing was run, so statements about visible results are deductions from the code. Points that could not be settled by reading are marked "not verified".

## 1. The versions being compared

| Name used here | Commit | What it is |
|---|---|---|
| **v6** | `b71936c5` (2026-12-21), tag `upstream-v6-base-2026-12-21` | Head of upstream's `v6` branch. An unfinished rewrite for Minecraft 26.1.2, Fabric and Sodium 0.9.2. Version string `6.0.0-snapshot.1`. |
| **4.3.8 release** | `b8ea42a3df92f0bf56fe6f3484f5dd84a3d12753` (2026-05-11) | The source that best matches the published `vibrancy-4.3.8.0+1.21.1-fabric.jar`. |
| **4.3.8 tip** | `2429b5dc` (2026-06-26), tag `upstream-4.3.8-reference` | Head of upstream's `1.21` branch. It still calls itself 4.3.8 but holds later, unreleased work. |

### The 4.3.8 tag is not the released 4.3.8

This matters to anyone adopting code. The tag points at the end of the `1.21` branch, well after the release.

The released jar was matched to `b8ea42a3` as follows. The class list is the same. Three asset files differ from the jar; `en_us.json` parses to identical data, and the visible differences in the others are blank lines or line endings. The next commit, `f7f9cbd6`, already differs in six asset files. The compiled bytecode was not compared method by method.

| Feature | 4.3.8 release | 4.3.8 tip |
|---|---|---|
| Sky light | Works | Does not work. The mesher call in `sky/impl/OverworldSkyLightStorage.kt` (about lines 638-692) is commented out and `collectors/SkyLightBlockMeshCollector.kt` is a stub. Broken by `5abe94f0`; the commit before it, `8da934c2`, still has it. |
| Inventory lights | Present, off by default | Removed in `3a4b9314` |
| Flicker | Absent | Added in `537c781d` |
| Shadow rays | Every texel tests every shadow quad | Rays step through a voxel grid, added in `4c3d1c51` |
| Block geometry | Collected by the mod itself, no Sodium dependency | Captured from Sodium's mesh builder, Sodium required |
| `maxHighQuality`, `shadowMapPower`, `translucentEnabled` options | Absent | Present |

**Take sky light and inventory lights from `b8ea42a3` to `8da934c2`, never from the tag.** Take flicker and the voxel grid from the tag.

Unless a path says otherwise, Kotlin paths below are relative to `src/main/kotlin/net/typho/vibrancy/`, Java mixins to `src/main/java/net/typho/vibrancy/mixin/`, and assets to `src/main/resources/assets/`.

## 2. Summary

| Subsystem | 4.3.8 | v6 | Gap in v6 |
|---|---|---|---|
| Block light shadows | Ray traced in a fragment shader into a texture per light | Six-face shadow map per light | Different trade-offs, see section 3 |
| Light on translucent terrain | Yes | No (TODO) | Water, ice and glass are not lit |
| Subtle lights | Light list per section, shape, offset, flicker, range | 18 x 18 x 18 colour texture per section | No shape, flicker, range or cross-section light |
| Sky light | Works in the release | Dormant, call commented out | Missing |
| Entity shadows | Yes, nearest lights only | Yes, all lights | No limits; several bugs |
| Light on entities | Not seen in the block light path | Yes (`renderDynamic`) | v6 is ahead |
| Specular | Configurable power model, `rtx/reflections` | Fixed formula, `rtx/material` | No options |
| Fog | Applied to light | Not applied | Light shows through fog |
| Flicker | Tip only | No | Missing |
| Inventory lights | Release only | No | Missing |
| Config | About 30 options, YACL screen | None | Missing |
| On/off switch | `modEnabled` | None | Missing |
| Mod compatibility | Sable, Flywheel, Create data | None; Create data left at the old path | Missing |
| Debug tools | Counters, profiler sections | Counters, shadow map preview, outlines | v6 is ahead |
| Threading | Worker pool | Render thread only | Missing |
| Library | Big Shot Lib | None | v6 is simpler |

## 3. Block light shadows

**4.3.8** (`block/impl/RayPointLight.kt`, `RayPointLightType.kt`, `vibrancy/neo/shaders/block/raytraced/`). Each light owns a mesh of the block faces around it and a texture with space for every texel of those faces. `blit.fsh` traces a ray from each texel to the light, through a storage buffer of block quads, and writes the result. The texture is redrawn only when nearby blocks change. `mesh.fsh` then draws the light's mesh with that texture. Shadows are exact to the texel, and translucent quads along the ray average their colours into a tint.

- Lights are frustum culled, sorted by distance and limited to `rayLightsMaxRendered`.
- Falloff is cubic (`attenuateNoCusp`).
- Lights within 32 blocks go through an intermediate target, then are composited. The tip limits that path to the nearest `maxHighQuality` lights.
- The shaders need storage buffers, so OpenGL 4.3.
- In the tip, `shadows/VoxelGridBuffer.kt` groups quads by block and the ray walks the grid. The grid lookup inside each step is still a linear search.

**v6** (`storage/RaytracedLight.kt`, `storage/BlockLightStorage.kt`, `vibrancy/shaders/raytraced_light/`). Each light owns a shadow map: six 144 x 144 faces side by side in one 864 x 144 colour and depth texture. Geometry is not copied. The light builds draw lists that point into Sodium's own region buffers, and draws them once per face. `render.fsh` draws the same terrain again with additive blending, comparing distance against the map.

- A second map holds translucent blocks and supplies a tint. A third holds entities.
- Maximum radius is 16 blocks. Falloff is linear, multiplied by the angle between surface and light.
- One light per render region is collected or redrawn each frame (`BlockLightStorage.kt:191-207`).
- Lights are skipped when none of their sections are visible. There is no distance limit and no maximum count.
- It works without storage buffers; shaders are GLSL 330.

**What v6 lacks:** a light limit, distance ordering, a radius limit for shadows, fog, light on translucent terrain (`RaytracedLight.kt:467`) and texel-exact shadow edges.

**What v6 does better:** no second copy of the terrain, no CPU meshing of its own, and a cost per shadowed pixel that does not depend on the number of quads.

## 4. Subtle lights

Subtle lights are the cheap, unshadowed glow used for blocks such as candles and glow lichen.

**4.3.8** (`block/impl/SubtleLightStorage.kt`, `SubtleLightInfo.kt`, `SubtleLightCullingMode.kt`, `shaders/block/subtle/`). Workers build a mesh per section and a buffer of its lights. Each vertex refers to a light, and results combine with maximum blending. Lights have an offset, a square or circular shape and (tip) flicker. Light from neighbouring sections is included. Hidden faces are culled by one of three modes, and sections beyond the render distance are skipped.

**v6** (`storage/SubtleLightSection.kt`, `shaders/subtle_light/`). Each section containing a subtle light gets a 3D RGB texture with one texel per block and a one-block border. The terrain is drawn again and samples the texture with linear filtering.

**What v6 lacks:** offset, shape, flicker, distance limit and brightness option. A section with no subtle light of its own gets no texture, so light stops at the section border (`TODO neighbors`, `BlockLightStorage.kt:122`). A section whose last subtle light is removed keeps its texture until the region is freed.

## 5. Sky light

**4.3.8 release** (`sky/impl/OverworldSkyLightStorage.kt`, `collectors/SkyLightBlockMeshCollector.kt`, `shaders/sky/overworld/`). A working sun and moon shadow map:

- Each chunk has a solid mesh and a translucent mesh, built by scanning every column from the surface to the bottom of the world.
- Two square maps, 1024 to 8192 texels a side, with a fisheye projection that gives more detail near the camera.
- Entity and block entity shadows within the entity shadow distance.
- The light path is tilted by 15 degrees, and `LevelRendererMixin.java` tilts the visible sky to match.
- Colour follows sunrise, moon brightness, rain and thunder.
- Settings per dimension in `rtx/sky_lights/<dimension>.json`.

Both maps are cleared and redrawn every frame.

**v6** (`SkyLight.kt`, `shaders/sky_light/`). The call is commented out at `Vibrancy.kt:358`. The class has a 4096 x 4096 map, a different fisheye function and support for the End flash. It ignores rain, thunder and moon phase, has fixed scale and strength, and contains the errors listed in [ADOPTION-PLAN.md](ADOPTION-PLAN.md). `assets/minecraft/rtx/sky_lights/overworld.json` is still shipped but nothing loads it.

## 6. Entity and block entity shadows

**4.3.8** (`RayPointLight.kt`, `dynamic_blit.fsh`). For the nearest `maxLights` lights within `distance` chunks, each entity is rendered into a list of quads with a bounding box. The shader tests the boxes, then the quads. Up to eight textures are handled per pass. Entities are taken from the level, so on 1.21.1 one that is off screen can still cast a shadow. Beacon beams are excluded; the tip also excludes glint (`Vibrancy.kt:58-63`). Vanilla's round blob shadow is turned off while entity shadows are on (`EntityRenderDispatcherMixin.java`).

**v6** (`storage/EntityShadowBuffer.kt`, `RaytracedLight.kt:297-345, 499-514`). Entities are drawn once per frame into a shared vertex buffer and then into the shadow map of every light that reaches them. `renderDynamic` also adds coloured light to visible entities.

**What v6 lacks:** limits on distance and light count, and tinted shadows from translucent entities (`RaytracedLight.kt:445`). It uses the render states prepared for the screen, so an off-screen entity probably casts no shadow (not verified in game).

## 7. Specular, flicker and pixel alignment

| | 4.3.8 | v6 |
|---|---|---|
| Specular | Power model, strength 3.5 and exponent 3 by default, can be turned off | `0.5 + 2 * exp(-distance) * material.r` (`raytraced_light/render.fsh:34`), fixed |
| Source texture | `textures/rtx/reflections/`, 219 single-channel PNGs | `textures/rtx/material/block/`, 270 files; red channel only is read |
| Flicker | Tip only: noise four times a second from the light position, `applyLight` in `include/fragment.glsl` | None |
| Pixel alignment | `include/pixel_alignment.glsl` | Same idea, applied to position in `render.fsh:27` |

Both versions add coloured light on top of vanilla lighting. Neither removes vanilla block light. 4.3.8's `TerrainLightTexture.kt` prepares a separate terrain lightmap, but the adjustment in it is commented out and it returns vanilla brightness.

v6 also replaces `PER_FACE_LIGHTING` with `NO_CARDINAL_LIGHTING` (`render/RenderPipelinesMixin.java`) and hides the End flash from the lightmap (`render/LightmapRenderStateExtractorMixin.java`). Both apply at all times.

## 8. Inventory and held lights

Inventory lights exist only in the 4.3.8 release: `shadows/RaytracedGuiGraphics.kt`, `GuiGraphicsMixin.java`, `GameRendererMixin.java`, `RayPointLightInfo.kt` (`renderInventoryLight`) and `inventory.fsh`. Light-emitting items in a screen light the screen around them. The feature is off by default and depends on the 1.21.1 GUI drawing code, which no longer exists in 26.x in that form.

Neither version has light from held items or from entities.

## 9. Configuration

v6 has no configuration at all. 4.3.8 has `VibrancyConfig.kt`, saved to `config/vibrancy.json`, with a YACL screen opened from Mod Menu.

A second set of defaults, called "potato" in the source, applies when the OpenGL renderer name contains `Intel`, `AMD Radeon(TM) Graphics`, or `Vega` without `RX`.

Values below are from the 4.3.8 tip. Entries marked † are absent from the release.

| Option | Default | Potato | Range |
|---|---|---|---|
| Mod enabled | on | on | |
| Use multithreading (development builds only) | on | on | |
| Async threads | 8 | 4 | 1-8 |
| Limit light brightness | off | off | |
| Flicker strength † | 1 | 1 | 0-2 |
| Reflections | on | on | |
| Reflection strength / exponent | 3.5 / 3 | same | 0.5-10 |
| Entity shadows | on | on | |
| Block entity shadows | on | off | |
| Entity shadow distance (chunks) | 4 | 3 | 1-16 |
| Entity shadow lights | 10 (release: 30) | 0 (release: 10) | 0-100 |
| Raytraced lights | on | on | |
| Maximum rendered | 400 | 200 | |
| Raytraced brightness | 1 | 1 | 0.1-2 |
| Shadow radius (blocks) | 6 | 6 | 1-16 |
| Maximum high quality † | 10 | 10 | 0-30 |
| Subtle lights | on | on | |
| Subtle render distance (chunks) | 6 | 6 | 1-16 |
| Subtle brightness | 1 | 1 | |
| Subtle culling | Solid neighbour | Non-air neighbour | Same, solid, non-air |
| Sky light | on | on | |
| Sky shadow distance (chunks) | 16 | 8 | 8-32 |
| Sky brightness | 1 | 1 | |
| Sky resolution | 4096 | 2048 | 1024-8192 |
| Sky shadow map power † | 8 | 8 | 1-8 |
| Sky translucent shadows † | on | on | |

Release only:

| Option | Default | Potato | Range |
|---|---|---|---|
| Inventory lights | off | off | |
| Inventory light scale | 8 | 8 | 4-32 |
| Inventory light brightness | 0.5 | 0.5 | 0.1-2 |
| Inventory light shadows | on | off | |

The screen has small errors that should not be copied: the reset value for entity shadow distance is 2 rather than the real potato default of 3, and flicker strength and shadow radius use the wrong tooltip keys.

v6 still ships the language entries for these options, along with entries for `alignPixels`, `raycastLightModel`, `inventoryLights` and `bare_bones_compat` that no code uses.

## 10. Key bindings and debug tools

- **4.3.8:** the bindings are commented out: F6 rebuild all, F7 toggle raytraced lights, F8 toggle subtle lights. It reports counters and names each stage for the profiler.
- **v6:** F8 reloads the light under the crosshair (`Vibrancy.kt:226-230`). The debug screen entry `vibrancy:info` (`debug/VibrancyDebugInfo.kt`) shows counters, outlines lights in the world and previews the selected light's shadow map.

## 11. Resource formats

| | 4.3.8 | v6 |
|---|---|---|
| Block lights | `rtx/block_lights/by_block/<block>.json` and `by_block_tag/<tag>.json` | `rtx/block_light/<block>.json` |
| Block tags | Yes | No |
| Inheritance | No | `parent`, but see the bug in ADOPTION-PLAN |
| Several packs changing one block | The highest pack's file replaces the others; a block file beats a tag | Files are merged in pack order |
| Shadowed type | `vibrancy:raytraced_point` | `vibrancy:raytraced` (also the default type) |
| Unshadowed type | `vibrancy:subtle` | `vibrancy:subtle` |
| Shadowed fields | `color`, `brightness`, `radius` required; `offset`, `enabled`, `flicker` (tip) optional | `color` required; `brightness` 1, `radius` 16, `offset` 0.5, `enabled` true by default |
| Subtle fields | `color`, `brightness` required; `offset`, `shape`, `flicker` (tip), `enabled` optional | `color`, `brightness` limited to 0-1, `enabled` |
| A bad file | Wrong or missing fields are logged and the block is skipped; malformed JSON still throws | Throws and fails the resource reload |
| Unknown field | Not rejected by the loader | Throws |
| Sky lights | `rtx/sky_lights/<dimension>.json` | Not loaded |
| Specular textures | `textures/rtx/reflections/` | `textures/rtx/material/` |
| Light tint textures | None; the block texture is used | `textures/rtx/transmission/` (13 files) |

Resource packs written for 4.3.8 have no effect in v6: the folder differs and the type name differs.

v6's `AtlasManagerMixin.java` builds two extra atlases, `transmission` and `material`, with the same layout as the block atlas, so one texture coordinate works for all three. Blocks without their own transmission texture reuse the normal one.

### Block data that changed

- Dropped in v6: amethyst cluster, crying obsidian, enchanting table.
- Added: redstone block, sculk sensor.
- Candles: 4.3.8 covers all through the `candles` tag. v6 has only `candle` and `white_candle`, so 15 colours are missing.
- Furnace, blast furnace and smoker changed from subtle to shadowed, radius 4.
- Soul torch, wall torch and lantern brightness 0.3 to 0.6; soul campfire 0.4 to 0.8.
- Redstone torch brightness 1.5 to 1, and its offset is gone.
- Copper bulb colour slightly changed.

### Bundled resource pack

`resource_packs/glowing_ores` (16 ore files and a ready-made zip) and the six Create files in `assets/create/rtx/block_lights/by_block/` still use the 4.3.8 path in v6, so v6 does not load them.

## 12. Compatibility with other mods

| Mod | 4.3.8 | v6 |
|---|---|---|
| Sodium | Release: not needed. Tip: required | Required; adds a 4-byte normal to every terrain vertex (`normal/CompactChunkVertexMixin.java`) |
| Sable | Lights and shadows follow moving structures; Sable Companion is bundled in the jar | Removed, commented out in the build |
| Flywheel | Instancing is turned off while block entities are captured (`VisualizationManagerMixin`) | None |
| Create | Block light data | Data present but not loaded |
| Iris | Declared as incompatible | No declaration, although the vertex format is changed |
| NeoForge | Supported | Commented out in `settings.gradle.kts` |

Sodium's extra normal depends on compiler-generated names (`lambda$getEncoder$0`) and on constants equal to 20, so any Sodium update can break it.

## 13. Startup checks

- **4.3.8:** if OpenGL 4.3 or storage buffers are missing, the mod disables itself and shows a screen, with separate wording for macOS. A similar check that disables the mod on AMD drivers is commented out (tip, `Vibrancy.kt:260-266`); the reason is not recorded. World loading waits up to 15 seconds for light work (`ReceivingLevelScreenMixin.java`).
- **v6:** no checks. The code casts Blaze3D objects directly to their OpenGL classes, so it fails on any other backend.

## 14. Threading

- **4.3.8:** `util/VibrancyThreadPool.kt` and `SortedAsyncTask.kt` build meshes on worker threads, nearest first. Uploads and drawing stay on the render thread.
- **v6:** all of its own work happens on the render thread: scanning sections for lights, filling the subtle textures and drawing shadow maps. It saves the meshing cost by reusing Sodium's buffers.

## 15. Other upstream branches

These were not read in full. The notes come from commit messages, file lists and the diffs named here.

| Branch | Tip | Of interest |
|---|---|---|
| `big_shot_v5` | `b1edfbc1` | Forward lighting: `raytraced_point.fsh` loops over the lights assigned to each section. `bc9b95ee` ("FINALLY WE HAVE BROKEN 200 FPS") moved the list lookup from the fragment to the vertex shader. |
| `wedges_again` | `34740cf5` | `1fb45cfb` repacks a region only when a visible section changed. `1fb067c4` threads the light storage. |
| `sky_lights_2` | `9b28d29e` | Origin of the inventory lights |
| `grid_point_lights` | `e8850f61` | Persistent mapping; the commit message says it made no difference |
| `compact_subtle` | `73796444` | Smaller subtle light data |
| `no_texture_subtle_lights` | `9231acc7` | `bc22388c` stops bad block light files from crashing |
| `gradient_optimization` | `deab306b` | An abandoned ray casting method |
| `block_model_cache` | `0a81ab31` | Merged into `1.21` |
| `sable` | `cb457fb1` | Sable support |
| `detached`, `sky_lights` | `88446c91`, `cdbd3453` | Not examined |
