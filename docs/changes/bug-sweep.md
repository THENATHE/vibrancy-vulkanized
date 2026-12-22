# Bug sweep before the first release

A read through all of the mod's code, shaders and data, looking for crashes, threading faults, leaks, stale state and settings that don't do what they say. Nothing here adds a feature. With default settings, the game's own textures and no fault in play, the picture is the same as before.

- Fork base: `50fa5725`
- Fork commits: `e08ed5af`..`2ef57cd6`, merged after the performance sweep in `aad7d0bc`, with more fixes up to `a2ede8f8`

Written before 0.3.0, when the mod was in Kotlin. The class of a `.kt` file named here is in `src/main/java` now, in the same package. See [java-rewrite.md](java-rewrite.md).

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

### After the merge

| Severity | Symptom | Cause | Fix | Verified |
|---|---|---|---|---|
| High | With LiteLights installed, the game crashed as soon as a world was shown | LiteLights ends the frame's render pass before translucent surfaces and starts another. Fabric's events still hand out the first one, and light was drawn with it | `Vibrancy.beginTranslucent`, `LevelRendererMixin.java`: translucent surfaces are lit with the pass the game itself draws them with | `beside` with LiteLights 1.3.8, crashed before |
| High | With LiteLights, Smooth vanilla light or Global Illumination took its shadows and water away | Both replaced its terrain shader with a changed copy of Sodium's | `TerrainShader.kt`: they are off while another mod's shader is in use, see [KNOWN-ISSUES.md](../KNOWN-ISSUES.md) | `beside`, `TerrainShaderTest` |
| Medium | On a device that rejects one of the shaders, it was compiled again for every draw that wanted it | The game only remembers successes | `LightPipelines.use` returns at once for a pipeline that failed. It is tried again after shaders were reloaded | `rt-rejected` |
| Medium | If only the ray query pipeline for entities was rejected, entities got no light from ray traced lights | Terrain fell back to shadow maps in that case, entities didn't | `BlockLightRenderer.giveUpRays`, used by both | `rt-rejected` |
| Medium | A model or renderer of another mod that throws when it is drawn a second time stopped the game | Its code runs inside `EntityGeometry` and `SurfaceAtlas` | `Offenders.kt`: it is left out from then on, with one line in the log. It casts no shadows and gets no light from this mod. Tried again after resources were reloaded | `offenders`, `OffendersTest` |
| Low | Sliders that can't be used had no text | The text was set past the method that also sets the one for that state | `SettingsList.kt` | Seen in `beside` |

## Limits that were marked as open

| Where | Now |
|---|---|
| `sky_shadow_term.glsl`, `block_light_surface.glsl`, `shadow_map.glsl` | The constants have a reason and their effect in blocks next to them |
| `SkyLight.kt`, brightness of End flashes | Named. The value is upstream's and was not tuned |
| `RaytracedLight.kt`, `MAX_LIGHT_RADIUS` | Says why it is 16: the width of a section, so a light only reaches its own and those next to it |

## Found and not fixed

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

- 132 unit tests pass. Two of the new ones for `SubtleLightStorage` fail with the code from before.
- 167 shader variants (334 stages) compile with glslangValidator and glslc and pass spirv-val, with both depth ranges. This was before the merge.

After the merge with the performance sweep and with all fixes above:

| Scenario | Options | Checks passed |
|---|---|---|
| `master-off` | Vulkan, OpenGL | 32 of 32 on each |
| `all` | Vulkan, OpenGL | 22 of 22 on each |
| `all` | Vulkan with Lithium 0.27.1, FerriteCore 9.0.0 and ScalableLux 0.3.0-alpha.0.10 | 22 of 22 |
| `settings` | OpenGL, `--pack qa/legacy_pack --pack resource_packs/glowing_ores` | 14 of 14 |
| `shading` | | 25 of 25 |
| `ambient` | | 21 of 21 |
| `ambient-traced` | `globalIllumination.mode="ray_traced"` | 33 of 33 |
| `rt` | `rayTracing.enabled=true`, without and with the validation layer | 41 of 41 on each, no messages |
| `rt-rejected` | `rayTracing.enabled=true`, `--pack qa/broken_entity_rays` | 8 of 8 |
| `lifetime` | Without and with the validation layer | 11 of 11 on each, no messages |
| `mobs` | Vulkan, against the build from before both sweeps | At most 2 of 255 apart, identical with the mod off |
| `crowd` | 100 lights, with entity shadows for up to 24, 64, 65 and 100 of them | 6 of 6. More lights only add shadows |
| `offenders` | A pig renderer that throws the second time | 6 of 6 |
| `beside` | LiteLights 1.3.8 | 6 of 6 |

`rt` needs `--setting rayTracing.enabled=true`, or it stops with "ray tracing never settled: off". The validation layer also needs `--prop skipImprovedTransparency=true`, as the game crashes in a render pass of its own without it. See [RT-DESIGN.md](../RT-DESIGN.md).
