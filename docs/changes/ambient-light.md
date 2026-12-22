# Smooth vanilla light per pixel, and global illumination

This record covers the second version of the "Smooth" choice for the game's own light, which replaces the one in `render-features.md`, and the new Global Illumination setting. Both read the same light volume. The code is the same on OpenGL and Vulkan and needs no ray tracing.

- Fork base: `745034cb`
- Kotlin files without a folder are in `src/main/kotlin/com/thenathe/vibrancyvulkanized/ambient/`, mixins in `src/main/java/com/thenathe/vibrancyvulkanized/ambient/mixin/`, shaders in `src/main/resources/assets/vibrancy/shaders/include/`.

## Added

| What | Where | How it works |
|---|---|---|
| A light volume around the camera | `AmbientLight.kt`, `AmbientWorker.kt`, `AmbientSolver.kt`, `AmbientAtlas.kt` | One value per block for 15 x 11 x 15 sections. Worked out on one background thread, section by section, visible and near ones first |
| Copies of blocks for that thread | `SectionSnapshot.kt`, `Voxels.kt`, `VoxelGrid.kt` | Block states become a small set of kinds: closed sides, light level, colour, tint, light |
| Smooth vanilla light | `RoundLight.kt`, `ambient_light.glsl` | See below |
| Global illumination | `BounceLight.kt`, `ambient_light.glsl` | See below |
| Terrain that reads the volume | `AmbientTerrain.kt`, `SodiumShaderPatch.kt`, `ambient_vertex.glsl`, `ambient_volume.glsl` | Sodium's own terrain shaders with four lines added or replaced while the game loads them |
| The same light on entities, block entities and particles | `AmbientSampler.kt` and three mixins | Reads the results on the processor and changes the light coordinates handed to the game's shaders |
| Test scenes | `AmbientQa.java`: `ambient`, `ambient-default`, `ambient-bench`, `ambient-terrain` | |

### Settings

| Field in `VibrancySettings` | Id in the config file | Type | Default | Range |
|---|---|---|---|---|
| `globalIllumination` | `globalIllumination.mode` | `GlobalIllumination` (`OFF`, `ON`, `RAY_TRACED`) | `OFF` | |
| `globalIlluminationStrength` | `globalIllumination.strength` | Float | `1` | 0.25 to 2 |
| `vanillaLight` (existing) | `appearance.vanillaLight` | `VanillaLightMode` | `UNCHANGED` | |

All of them apply at once. Terrain is not built again.

### Smooth vanilla light

The game counts light from block to block and never diagonally, which gives diamonds with steps. "Smooth" starts from the same lamps and the same open sky, and changes three things about how the result looks:

1. Light also goes diagonally by the length of the way, so that it falls off in circles. It still has to go around walls, and never passes where two blocks only touch by an edge.
2. The falloff is steeper near lamps and flatter further out, like in shader packs.
3. Surfaces that face the light are up to 40 % brighter and those that face away darker. The shader looks at the volume a second time, about one block in front of the surface, to find out.

Light is looked up for every pixel. The cost of a step (`RoundLight.STEP`) and the curve (`AmbientSampler.shapeBlockLevel`) are balanced so that a lit floor is as bright on average as before, and a unit test holds them to that within 8 %. Sky light only gets the round falloff.

Light levels are never written. Spawning, crops, the debug screen and everything else that asks the game for light see the same as always.

### Global illumination, "On"

For every surface, the solver works out how much light it gets from the mod's lights, with a ray through the blocks to each light, and from the sun or moon, with a ray of up to 64 blocks. It multiplies that by the colour the block has on a map. Then every block next to a surface follows 96 rays of 13 blocks and averages what they hit. A pass with a third of the rays in between adds the second bounce.

- A ray stops at the first wall. Light never gets into a sealed room, and filtering between blocks leaves solid ones out.
- Nothing depends on the camera, on earlier frames or on chance, so there is nothing that could flicker or lag behind.
- Eight sets of rays alternate between neighbouring blocks and are blurred together twice. That removes blotches as well as several times the rays would.
- Corners get less than open surfaces, as part of what they see is the wall next to them.
- It is added in proportion to how dark a place still is. Bright surfaces stay as they are.
- Changes to blocks show once the sections around them are done, 2 ticks in the test scene.

### Alternatives that were rejected

| Alternative | Why not |
|---|---|
| Smoothing the light in the vertices of terrain, as before | No visible difference, as the game already blends between blocks. Needs all terrain built again to switch it |
| A pass over the finished picture that adds light | One more draw of all terrain, light can only be added, and fog and glass have to be redone |
| Global illumination in screen space | Depends on what is on screen, so light vanishes when its source leaves the picture |
| Spreading coloured light from block to block | Diamonds again, and light goes around corners as if it had no direction |
| Working it out on the graphics card | OpenGL 3.3 has no compute shaders or storage buffers. It would need the same copies of blocks |
| 3D textures | The game's rendering API has none |

## Ray Traced

Choosing it does the same as "On". The setting's description says so, along with the reason if the device can't trace rays, and the log has one line about it. It is not built because it needs changes to the ray tracing code, which was being reworked at the same time.

### Design

Keep the volume as the source of light and use rays for what it can't do, which is detail smaller than a block:

1. `AmbientTerrain` gets a third variant of Sodium's fragment shader with `GL_EXT_ray_query` and `GL_EXT_buffer_reference`. Sodium's fragment shader is `#version 460` already, which these need.
2. Each pixel traces 2 to 4 short rays (4 to 8 blocks) in directions fixed to the texel of the block texture, so that there is no noise that moves with the camera.
3. Where a ray hits something, the volume is read half a block in front of the hit. Where it doesn't, it is read at the end of the ray. The average replaces the value read at the surface.
4. The share of rays that hit something nearby gives contact shadows.
5. Beyond about 32 blocks the shader falls back to the plain volume, blended over the last 8.

### What it needs from the ray tracing code

| File | Change |
|---|---|
| `rt/RayTracing.kt` | A read-only accessor, such as `terrainScene(): TerrainScene?`, with the address of the scene, its origin and which sections are ready. Null while ray tracing is off or has failed |
| `rt/TracedTerrain.kt`, `rt/SectionSelection.kt` | Sections around the camera have to be chosen as well. Now only those near block lights are in the structure, so most rays would find nothing and let light through walls |
| `rt/RayTracing.kt`, `provider()` | It has to start for global illumination even if ray traced shadows are off |
| `ambient/AmbientAtlas.kt` | Address and origin as another 32 bytes of the uniform buffer. Sodium uses the push constants |
| `ambient/TracedIllumination.kt` | Return the real reason, and choose the variant |

Until a section is in the structure, its pixels have to use the plain volume.

## Changed

| What | Before | Now |
|---|---|---|
| Smooth vanilla light | Averaged into the vertices while terrain was built | Per pixel, from the volume. Entities, block entities and particles follow it |
| Switching between "Leave It Alone" and "Smooth" | Built all terrain again | Shows within a few frames |
| Description of the Vanilla Light setting | | Says what Smooth looks like now |
| `ChoiceSetting` | | Can add a notice to its description |

## Adopted

Nothing from 4.3.8. The brightness of the mod's lights on a surface follows the formula in `block_light_surface.glsl`, without highlights.

## Removed or deferred

| What | State |
|---|---|
| `render/VanillaLight.kt`, `render/SmoothedLight.kt`, `ext/LightDataCacheExt.java` and the four `mixin/light/` mixins | Removed, replaced by the volume |
| Ray traced global illumination | Designed, see above |
| Colour of bounced light on entities | They only get brighter. The game's light coordinates have no colour |
| Light of End flashes in global illumination | Left out, they are over before the light could be worked out |
| Terrain further than 112 blocks | Looks as it does with both off. Both effects fade out over the last 16 blocks |

## Optimizations

- With both off there is no thread, no memory and no other shader. Sodium draws with its own pipelines.
- No additional draws. Smooth reads 4 more texels of the volume and 2 of the light map per pixel, global illumination 2.
- Sections of nothing but air are never solved. What is on the ground at their bottom belongs to the section below.
- Shadows of the sun are only followed again after it has moved by 5 degrees or changed by 6 %, and that has lasted for a quarter of a second.
- When surfaces turn out to be lit as before, nothing around them is worked out again.

### Cost

Measured on a Radeon RX 9070 XT with Vulkan in one session, average of rounds 2 and 3 of `ambient-bench` at 1280x720. The frame is limited by the processor there. These runs were made before the second bounce was added, which only concerns the background thread.

| Scene | Both off | Smooth | Global illumination | Both |
|---|---|---|---|---|
| Cave | 1.11 ms | 1.16 ms | 1.14 ms | 1.14 ms |
| Sunlit room | 0.97 ms | 1.00 ms | 0.98 ms | 1.02 ms |
| Field of torches | 1.68 ms | 1.76 ms | 1.75 ms | 1.73 ms |

At 1920x1080 all differences are smaller than those between two rounds of the same setting, about 0.4 ms. Graphics time alone was not measured, nor was OpenGL.

- Background thread: about 1 ms per section for Smooth and 3 ms for global illumination in the test scenes, 3 to 8 ms for both in generated terrain. After a teleport into generated terrain it is busy for 3 to 6 seconds. With global illumination it is also busy whenever the sun has moved by 5 degrees, about every 14 seconds.
- Render thread: at most about 0.7 ms per frame for copying newly loaded sections, and only while there are any. Changed sections are always copied at once.
- Graphics memory: 16 MB for each of the two. Main memory: up to about 32 KB per section and effect for entities, so 32 MB with both and all places in use, and the copies of blocks.

## What it touches in the game and in Sodium

| Where | What for |
|---|---|
| Sodium's `DefaultChunkRenderer.render`, its call to `RenderSystem.getCompiledPipeline` | Draws with the variant, and binds its textures |
| Sodium's `blocks/block_layer_opaque.vsh` and `.fsh` | Read at runtime and patched by four anchors (`SodiumShaderPatch.kt`). No Sodium code is part of the mod |
| Sodium's `RenderSectionManager.renderLists`, `LocalSectionIndex` | Which sections are visible |
| `ShaderManager.Configs.getShader` | Hands out the patched shaders |
| `LevelExtractor.setSectionDirty` | Notices changed blocks and light |
| `EntityRenderer.getPackedLightCoords`, `BlockEntityRenderState.extractBase`, `Particle.getLightCoords` | Light on things that aren't terrain |
| `LightmapRenderState.skyFactor` | How bright the game draws the sky's light |

## Known risks

- A Sodium version with other shaders can lack the anchors. Then both effects are off, with one line in the log, and terrain is drawn as usual. The mixin into `DefaultChunkRenderer` has to be checked with every Sodium update.
- Resource packs that replace Sodium's terrain shaders get the same patch, or both effects are off.
- There is room for 500 sections. Where more are in range, the furthest that weren't on screen lately do without, and get a place when the camera comes closer.
- After a teleport the background thread needs some seconds for everything in range. What is on screen comes first and fades in.
- Rooms with several lamps come out slightly brighter with Smooth, open ground slightly darker. The balance was made for the middle.
- The colour of a surface is the one it has on maps, moved towards grey. Biome colours of grass and leaves are not taken into account.
- Slabs and stairs only block light and rays on sides they fill completely, like in the game's light engine.
