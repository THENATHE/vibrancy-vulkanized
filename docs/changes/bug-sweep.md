# Bug sweep before the first release

A read through all of the mod's code, shaders and data, looking for crashes, threading faults, leaks, stale state and settings that don't do what they say. Nothing here adds a feature. With default settings, the game's own textures and no fault in play, the picture is the same as before.

- Fork base: `50fa5725`
- Fork commits: `e08ed5af`..`2ef57cd6`

## Fixed

| Severity | Symptom | Cause | Fix | Verified |
|---|---|---|---|---|
| High | With a resource pack of a higher resolution than the game's textures, highlights were missing from most of each block, and light through water, lanterns and flames was wrong | The overlays in `rtx/material` and `rtx/transmission` are 16 pixels wide. They were placed at the larger sprite's corner at their own size, and the rest of its place stayed empty | `SpriteScaling.kt`: an overlay is scaled to the size of the sprite it belongs to, frame by frame (`AtlasManagerMixin.java`, `Vibrancy.kt`) | `SpriteScalingTest`. `surfaces` with all block textures doubled, against the plain ones: in `glass-improved-strong` 2.7 % of pixels differed before, 0.2 % now |
| High | With Smooth vanilla light and Global Illumination on, turning one off took the other away as well, until blocks changed or the camera moved far enough | All tiles of the light volume were freed on any change, but the worker only sends light again for a part that was turned on | `AmbientLight.kt`: tiles are only freed if a part is new | `lifetime`: the largest difference to the picture from before was 79 of 255, now 1 |
| Medium | After leaving a world the level stayed in memory, with the light volume, its thread, the shadow maps and the structures for ray tracing, for as long as the player was in the menu | Everything is cleaned up while a frame is prepared, and without a level there are none | `Vibrancy.kt`: freed on the first tick without a level | `lifetime`: the level can be collected, which it couldn't before |
| Medium | Turning the mod off, or sky light or lights with shadows alone, kept their shadow maps and the ray tracing scene | The same clean-up was missing there. A sky map of 4096 pixels alone takes 64 MiB | `BlockLightRenderer.stop`, `SkyLight.stop`. They come back when turned on again | `master-off`, `all` |
| Medium | The glow of subtle lights ended at the border of a chunk that had been unloaded and loaded again next to one that stayed | A section without lights of its own was only entered when its neighbour's lights changed | `SubtleLightStorage.setHasLights` | `SubtleLightStorageTest`, failed before |
| Low | Entries for subtle lights at the edge of the loaded area were never removed after a world was left or chunks were reloaded with F3+A | Sodium deletes whole regions then, and these entries are in none | `SubtleLightStorage.onRegionRemoved` | `SubtleLightStorageTest` and `lifetime`, both failed before. 9 were left over, now none |
| Low | After an error, not an exception, while a section was meshed for ray tracing, that section was waited for without end. Eight of those stopped all meshing | Only `RuntimeException` was caught | `SectionMesher.java`: everything is caught, the section casts no ray traced shadows | By reading |
| Low | A resource pack with shaders that don't fit Smooth light, Global Illumination, Faux PBR or Raking Light turned them off until a restart, also after the pack was removed | The flag was never reset | `AmbientTerrain.retry`, `SurfaceShading.retry`, called after shaders were reloaded | By reading |
| Low | Sky shadows could stay as they were after blocks changed while the game's time doesn't advance | They were redrawn once per tick of the game's time at most | `SkyShadowMapProvider.kt`: also after 50 ms | `lifetime`: with time frozen, a second change of blocks caused no update before, now it does |
| Low | Presses of the key that reloads a light (F8) were kept until a light was looked at with the debug screen open, and then all applied | They were only taken while that light's details were drawn | `VibrancyDebugInfo.handleInput`, once per tick. The key now also works without the debug screen | By reading |
| Low | For a moment the light volume could count as finished with work left. Only tests and the debug screen look at that | The flag was reset before the task was added | `AmbientWorker.submit` | By reading |
| Low | Light on translucent blocks at the edge of a boat could be wrong on strict drivers | `subtle_light/render.fsh` took derivatives after a `discard`, where they are undefined | They are taken first | Compiles, no difference seen on the test card |

## Limits that were marked as open

| Where | Now |
|---|---|
| `sky_shadow_term.glsl`, `block_light_surface.glsl`, `shadow_map.glsl` | The constants have a reason and their effect in blocks next to them |
| `SkyLight.kt`, brightness of End flashes | Named. The value is upstream's and was not tuned |
| `RaytracedLight.kt`, `MAX_LIGHT_RADIUS` | Left alone, see below |

## Found and not fixed

In files that were being rewritten at the same time:

| Where | Fault | Proposal |
|---|---|---|
| `LightPipelines.use` | A pipeline that a driver rejects is compiled again for every draw that wants it, as the game only remembers successes. That would stutter badly on such a device | Return at once for pipelines in `failed`, and empty that set after shaders were reloaded |
| `RaytracedLight.renderDynamic` | If only the ray query pipeline for entities is rejected, entities get no light from ray traced lights. Terrain falls back to shadow maps in that case | Call `RayTracing.fail` as `BlockLightRenderer.render` does |
| `RaytracedLight.MAX_LIGHT_RADIUS` | Marked with a TODO without saying what is open | Say that it is the reach the search for entities and chunks is made for |

Elsewhere:

- Models of other mods are asked for their quads in `SurfaceAtlas`, and entities are submitted a second time in `EntityGeometry.build`. One that throws there stops the game. No mod that does was found.
- The copied transmission sprite shares its image with the original, and both make mipmaps from it on worker threads. Only the colour of fully transparent pixels can be written twice, and closing an image twice is harmless.
- `uk_ua.json` has 13 of 111 texts. The rest are shown in English.

## Checked without findings

- The faults 1 to 19 of [ADOPTION-PLAN.md](../ADOPTION-PLAN.md) are gone from the code. S6 is as well.
- Lights whose surroundings are in a region that Sodium deletes: the region has no storage left by then, so nothing reads freed memory.
- Buffers, textures and views can be closed twice on both backends.
- Settings: broken files are kept beside the new one, unknown keys stay, writing replaces the file in one step.
- Every text the code asks for is in `en_us.json`.
- With improved transparency the water mask exists in every frame, and the frame always ends.

## Tests

All on a Radeon RX 9070 XT with Mesa 26.3.2 on Linux. Other graphics cards and systems were only considered by reading.

- 121 unit tests pass. Two of the new ones for `SubtleLightStorage` fail with the code from before.
- 167 shader variants (334 stages) compile with glslangValidator and glslc and pass spirv-val, with both depth ranges.

| Scenario | Options | Result |
|---|---|---|
| `master-off` | Vulkan, Vulkan with `rayTracing.enabled=true`, OpenGL | Passed |
| `all` | Vulkan, OpenGL | Passed |
| `settings` | `--pack qa/legacy_pack --pack resource_packs/glowing_ores` | Passed |
| `shading`, `ambient` | | Passed |
| `ambient-traced` | `globalIllumination.mode="ray_traced"` | Passed |
| `rt` | `rayTracing.enabled=true` | Passed |
| `rt` | The same with the validation layer and `--prop skipImprovedTransparency=true` | Passed, no messages |
| `lifetime` | Without and with the validation layer | Passed, no messages. The build from before fails six of its checks |

`rt` needs `--setting rayTracing.enabled=true`, or it stops with "ray tracing never settled: off". With the validation layer and without `skipImprovedTransparency` the game crashes in a render pass of its own, as described in [RT-DESIGN.md](../RT-DESIGN.md).
