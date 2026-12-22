# Less work per frame

A pass over the code that runs every frame, done before the first release. It removes repeated work: the same state bound again, the same thing looked up again, the same list allocated again. No setting changed, and no effect was made simpler to save time. The largest gain is in scenes with many entities near lights.

- Fork base: `50fa5725`
- Fork commits: `0554d955`..`ec2c607d`
- State: complete. What is left is in [OPTIMIZATION-OPPORTUNITIES.md](../OPTIMIZATION-OPPORTUNITIES.md)
- Kotlin files without a folder are in `src/main/kotlin/com/thenathe/vibrancyvulkanized/render/`.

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

Timing scenario on Vulkan, Radeon RX 9070 XT, Ryzen 7 5800X3D, on a virtual display. One run of the old build and one of the new build, one after the other. Other test clients ran on the same machine during part of the session, so small differences mean nothing. "Processor" and "Memory" are what the mod itself uses and allocates per frame. "Graphics" is the main pass, with the preparation before it in brackets.

| Scene | Settings | Processor, ms | Memory, KB | Graphics, ms |
|---|---|---|---|---|
| Few lights | Defaults | 0.046 → 0.046 | 9.4 → 6.0 | 0.30 (0.30) → 0.30 (0.30) |
| | Everything on | 0.124 → 0.124 | 12.0 → 8.5 | 0.81 (0.81) → 0.81 (0.81) |
| 81 lights | Defaults | 0.295 → 0.290 | 64.1 → 27.8 | 1.22 (1.22) → 1.21 (1.22) |
| | Everything on | 0.415 → 0.412 | 69.2 → 32.9 | 1.55 (1.56) → 1.72 (1.72) |
| Entities | Defaults | **2.484 → 0.853** | **528.6 → 134.2** | 0.70 (0.84) → 0.69 (0.84) |
| | Everything on | **2.843 → 0.952** | **558.6 → 139.5** | 1.56 (1.71) → 1.54 (1.69) |
| Terrain | Defaults | 0.667 → 0.639 | 180.2 → 123.8 | 0.53 (0.61) → 0.67 (0.74) |
| | Everything on | 1.093 → 0.793 | 196.8 → 129.1 | 1.43 (2.19) → 1.88 (1.95) |

- With entities, the mod takes about a third of the processor time it did. The whole frame went from 5.01 to 3.77 ms at defaults.
- With few lights, 81 lights and terrain at defaults, processor time did not change by more than the noise. Only memory went down.
- The old build's row for terrain with everything on was still settling when it was measured. Do not read its processor time as a gain.
- **Graphics time in the terrain scene was higher in the new run** (0.53 to 0.67 ms at defaults), and so was 81 lights with everything on (1.55 to 1.72 ms). The cause was not looked into. In terrain, an earlier run of the old build had 0.60 ms and one of a nearly finished new build 0.58 ms, so runs of that scene differ by about as much. A slowdown there is not ruled out.

### Effect on the picture

The scenario `mobs`, old build against new build, at 12 combinations of time, brightness and transparency:

| | Mod off | Normal brightness | Block light at four times the strength |
|---|---|---|---|
| Vulkan | Identical | At most 2 of 255 | At most 2 of 255 |
| OpenGL | Identical | At most 6 of 255, 1 pixel above 2 | At most 24 of 255, 20 pixels above 2 |

- The 24 is a single pixel on a chicken. The rest are pixels along shadow edges, up to 5 darker, and the same in every run of the new build. Reading from a row of a larger texture probably rounds differently there. That was not proven.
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

Not tested: other graphics cards, the single and indirect draw forms, large numbers of entities from other mods.

## Known risks

- Entity shadows of all lights need a texture as high as 144 times the number of lights with entities. The setting for that number goes up to 100 (24 by default), which is 14,400 pixels. On a device with a lower limit, the lights past it have no entity shadows. Only up to 24 lights at once were tried in the game; growing past 64 is covered by a unit test.
- The texture does not shrink until the game is closed.
- Entity ids depend on a field added to `EntityRenderState`. Render states made by other mods without an entity have no id, and are treated as before.
