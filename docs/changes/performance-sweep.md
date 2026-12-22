# Less work per frame

A pass over the code that runs every frame, done before the first release. It removes repeated work: the same state bound again, the same thing looked up again, the same list allocated again. No setting changed, and no effect was made simpler to save time. The largest gain is in scenes with many entities near lights.

- Fork base: `50fa5725`
- Fork commits: `0554d955`..`ec2c607d`
- State: complete. What is left is in [OPTIMIZATION-OPPORTUNITIES.md](../OPTIMIZATION-OPPORTUNITIES.md)
- Kotlin files without a folder are in `src/main/kotlin/com/thenathe/vibrancyvulkanized/render/`.

Written before 0.3.0, when the mod was in Kotlin. The class of a `.kt` file named here is in `src/main/java` now, in the same package. See [java-rewrite.md](java-rewrite.md).

## Added

| What | Where | How it works |
|---|---|---|
| Batches of entity models | `EntityBatch.kt` | Models with the same vertex format, texture and material are drawn together. A batch is compared by identity, so finding one builds no strings |
| Several draws in one call | `QuadDraws.kt` | One reusable buffer of draws. Vulkan gets them as one multi draw |
| Scenario `mobs` | `VibrancyQa.java` | A frozen crowd between torches, for comparing the pictures of two builds |
| Unit tests | `EntityBatchKeyTest`, `PipelineVariantTest`, `EntityShadowMapsTest`, `CubeShadowProjectionTest` | Batch keys, pipeline options, how the shared texture grows, and which cube faces a box can be seen in |

## Changed

- **Entity shadows of all lights share one texture and one render pass.** Each light had its own maps and passes. Now each light is a row of 864 x 144 pixels, and its row number is part of what the shader gets per light. The texture grows with the number of lights that have entities near them and is kept for the next frame. `EntityShadowMaps.kt`, `shadow_term.glsl`.
- **Entity light is drawn per batch**, for block lights, sky light and global illumination. State is bound once per batch instead of once per model. A light still only draws the entities it reaches. The order of draws changes, which does not matter: light is added up, and shadow maps keep the nearest depth. Upstream: `storage/RaytracedLight.kt`, `SkyLight.kt`.
- **Pipelines are found by format and options.** The name with all options used to be put together for every lookup. `LightPipelines.kt`.
- **An entity's id is a field of its render state**, not an entry in Fabric's map of extra data. `EntityRenderStateMixin.java`.
- **Lists of lights, draws and textures are kept between frames** and cleared. `BlockLightRenderer.kt`, `EntityGeometry.kt`, `ShadowMapProvider.kt`.
- **A region's vertex buffer is not bound again** when the next draw uses the same one. `BlockLightRenderer.kt`.

## Adopted from 4.3.8

None.

## Removed or deferred

- **Keeping entity shadows that did not change**, and models that did not change: there is no safe way to tell. See item 6 in the optimization list.
- **One texture for the terrain shadows of all lights**: a larger change, and the scene that would gain is limited by the graphics card.
- **The list work in subtle lights and in the ray tracing budget**: small, and only in some scenes.

## Optimizations

### Measured

Timing scenario on Vulkan, Radeon RX 9070 XT, Ryzen 7 5800X3D, on a virtual display. The old build (`50fa5725`) and the new one took turns, three runs each and four in the terrain scene. The table has the mean. "Processor" is what the mod itself uses per frame, "Graphics" is the main pass, with its range.

| Scene | Settings | Processor, ms | Graphics, ms | Range, old | Range, new |
|---|---|---|---|---|---|
| Few lights | Defaults | 0.042 → 0.046 | 0.295 → 0.297 | 0.294 to 0.295 | 0.297 to 0.298 |
| | Everything on | 0.101 → 0.105 | 0.802 → 0.802 | 0.797 to 0.805 | 0.800 to 0.804 |
| 81 lights | Defaults | 0.272 → 0.237 | 1.230 → 1.231 | 1.226 to 1.233 | 1.228 to 1.235 |
| | Everything on | 0.355 → 0.339 | 1.981 → 1.937 | 1.845 to 2.176 | 1.750 to 2.143 |
| Entities | Defaults | **2.505 → 0.704** | 0.700 → 0.693 | 0.697 to 0.706 | 0.690 to 0.698 |
| | Everything on | **2.892 → 0.871** | 1.570 → 1.548 | 1.564 to 1.575 | 1.541 to 1.552 |
| Terrain | Defaults | 0.583 → 0.457 | 0.604 → 0.608 | 0.600 to 0.609 | 0.601 to 0.619 |
| | Everything on | 0.787 → 0.711 | 1.776 → 1.774 | 1.751 to 1.786 | 1.701 to 1.818 |

- With entities, the mod takes less than a third of the processor time it did.
- **Graphics time did not change.** The first comparison, one run each, had shown 0.53 → 0.67 ms for terrain at defaults and 1.43 → 1.88 ms with everything on. Its scene was not the same in both runs: a player starts at a random place near the world's spawn, so other land was in view, and between 7 and 10 lights. One run even stood in a ravine. The scenario now always starts at the spawn itself.
- With 81 lights and everything on, runs of the same build differ by up to 0.4 ms. The 1.55 → 1.72 ms of the first comparison is within that.
- Another project's test client ran during part of the first two rounds in the flat scenes. The third round and all terrain runs had the machine to themselves.
- Memory, from the first comparison: 528.6 → 134.2 KB per frame with entities at defaults, 64.1 → 27.8 KB with 81 lights.

### Effect on the picture

The scenario `mobs`, old build against new build, at 12 combinations of time, brightness and transparency:

| | Mod off | Normal brightness | Block light at four times the strength |
|---|---|---|---|
| Vulkan | Identical | At most 2 of 255 | At most 2 of 255 |
| OpenGL | Identical | At most 6 of 255, 1 pixel above 2 | At most 24 of 255, 20 pixels above 2 |

- The OpenGL row is from the software renderer (llvmpipe), which the virtual display uses. The 24 is a single pixel on a chicken. The rest are pixels along shadow edges, up to 5 darker. With OpenGL on the graphics card, 2 pixels differ by more than 2.
- **They come from rounding while the maps are drawn, not from where they are read.** A build that only moves every light's row further down, with all else equal, changes 6 to 8 pixels in the same way, by up to 34. Runs with the same row don't differ. The software renderer rounds edges and depth by their position in the texture, and a shadow map pixel that flips covers several on screen.
- Reading was made exact as well: the row is now only added to whole pixels, so the blend between them keeps all its digits (`shadow_map.glsl`). That took one of the 2 pixels on the graphics card away and none on the software renderer.
- On OpenGL, chickens are not always frozen in the same pose, so most pairs of runs differ in their outlines, two runs of the old build as well (up to 218). The table uses a pair with the same poses.
- `master-off` differs in about 50 pixels between runs, two runs of the old build included. The checks for "off is identical to no mod" are made within a run and passed.

## Tests

| Run | Device | Result |
|---|---|---|
| Unit tests | | 122 passed |
| `all` | Vulkan, OpenGL | 22 checks passed on each |
| `master-off` | Vulkan, OpenGL | 32 checks passed on each |
| `shading` | Vulkan | 25 checks passed |
| `ambient` | Vulkan | 21 checks passed |
| `ambient-traced` | Vulkan | 33 checks passed |
| `rt` | Vulkan | 41 checks passed |
| `rt` with the validation layer | Vulkan | 41 checks passed, no messages |

`mobs` was also started with the validation layer. It stopped at the game's improved transparency, with an error in the game's own `LevelRenderer.executeOit`. `rt` leaves that part out for the same reason. The pictures before it, with entity shadows and light, gave no messages.

These are from the sweep itself. The runs after the bug sweep was merged are in [bug-sweep.md](bug-sweep.md).

Not tested: other graphics cards, the single and indirect draw forms, large numbers of entities from other mods.

## Known risks

- Entity shadows of all lights need a texture as high as 144 times the number of lights with entities. The setting for that number goes up to 100 (24 by default), which is 14,400 pixels. On a device with a lower limit, the lights past it have no entity shadows. Up to 100 were tried in the game (scenario `crowd`).
- The texture does not shrink while a world is open. It is freed when the world is left and when the mod or lights with shadows are turned off.
- Entity ids depend on a field added to `EntityRenderState`. Render states made by other mods without an entity have no id, and are treated as before.
- Found while measuring, in both builds: ray traced global illumination can settle very slowly. The number of rays per frame follows from the time a ray took before (`RayPace.kt`). With few rays that is mostly the fixed cost of a pass, which makes rays look slow and keeps their number at its minimum of 20,000. In the terrain scene with everything on, 2 of 4 runs of the old build and all 4 of the new one were still at work when they were measured. That code did not change. Shorter frames give rays less time, though, so the faster build may get there more easily. Not fixed.
