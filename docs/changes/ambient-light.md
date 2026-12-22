# Smooth vanilla light per pixel, and global illumination

This record covers the second version of the "Smooth" choice for the game's own light, which replaces the one in `render-features.md`, and the new Global Illumination setting. Both read the same light volume. The code is the same on OpenGL and Vulkan. Only the "Ray Traced" choice needs ray tracing.

- Fork base: `745034cb`
- Kotlin files without a folder are in `src/main/kotlin/com/thenathe/vibrancyvulkanized/ambient/`, mixins in `src/main/java/com/thenathe/vibrancyvulkanized/ambient/mixin/`, shaders in `src/main/resources/assets/vibrancy/shaders/include/`.

Written before 0.3.0, when the mod was in Kotlin. The class of a `.kt` file named here is in `src/main/java` now, in the same package. See [java-rewrite.md](java-rewrite.md).

## Added

| What | Where | How it works |
|---|---|---|
| A light volume around the camera | `AmbientLight.kt`, `AmbientWorker.kt`, `AmbientSolver.kt`, `AmbientAtlas.kt` | One value per block for 15 x 11 x 15 sections. Worked out on one background thread, section by section, visible and near ones first |
| Copies of blocks for that thread | `SectionSnapshot.kt`, `Voxels.kt`, `VoxelGrid.kt` | Block states become a small set of kinds: closed sides, light level, colour, tint, light |
| Smooth vanilla light | `RoundLight.kt`, `ambient_light.glsl` | See below |
| Global illumination | `BounceLight.kt`, `ambient_light.glsl` | See below |
| Terrain that reads the volume | `AmbientTerrain.kt`, `SodiumShaderPatch.kt`, `ambient_vertex.glsl`, `ambient_volume.glsl` | Sodium's own terrain shaders with four lines added or replaced while the game loads them |
| The same light on entities, block entities and particles | `AmbientSampler.kt` and three mixins | Reads the results on the processor and changes the light coordinates handed to the game's shaders |
| Test scenes | `AmbientQa.java`: `ambient`, `ambient-default`, `ambient-bench`, `ambient-terrain`, and for Ray Traced `ambient-traced`, `ambient-traced-entities`, `ambient-traced-bench`, `ambient-traced-terrain` | |

### Settings

| Field in `VibrancySettings` | Id in the config file | Type | Default | Range |
|---|---|---|---|---|
| `globalIllumination` | `globalIllumination.mode` | `GlobalIllumination` (`OFF`, `ON`, `RAY_TRACED`) | `OFF` | |
| `globalIlluminationStrength` | `globalIllumination.strength` | Float | `1` | 0.25 to 2 |
| `vanillaLight` (existing) | `appearance.vanillaLight` | `VanillaLightMode` | `UNCHANGED` | |

All of them apply at once, except that "Ray Traced" can need a restart, see below. Terrain is not built again.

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

"Ray Traced" replaces the light volume on blocks near the camera with light traced from their real surfaces. It needs Vulkan and a graphics card with ray queries. Everywhere else it is the same as "On".

### What it gives over "On"

| | On | Ray Traced |
|---|---|---|
| Detail | One value per block | 5 x 5 values on every block face, also on slabs, stairs and carpets |
| What stops light | Blocks that fill a whole side | The real geometry, as well as the texture of cutout blocks and the colour of glass |
| Direction | One value for all sides of the air in front of a wall | Every face gathers from what it faces. A white wall between a red and a blue one is tinted from both sides |
| How far light gets | 13 blocks | 16 blocks, so more of it reaches the back of a room |
| Entities | Brighter, without colour | Lit from six sides in the colour of what is around them, up to 32 blocks away |

The difference is largest indoors with a small opening, on pale walls near coloured ones, and on entities. **In a cave of a single kind of stone and in open country by day it is hard to see**, and there "On" is the better deal.

### How it works

The light is kept on the surfaces, not worked out per pixel, so nothing depends on the camera or on earlier frames.

1. Every face that lies along a block's sides, up to 4 sections from the camera to the sides and 2 up and down, gets a page of 5 x 5 texels in a 2048 x 2048 texture. There is room for 167,281 faces.
2. For each face, rays to the mod's lamps and to the sun or moon tell how brightly it is lit. That times the average colour of its texture, with the biome's tint, is the light it gives off.
3. Two passes send that light on from face to face.
4. Each texel sends 192 rays of 16 blocks in 12 rounds and averages what it hits. The first round is shown at once, the rest when all are done.
5. A filter along the flat surface evens out what is left of the pattern of rays.
6. Sodium's terrain shader reads the page of its pixel's face. No rays are sent while drawing.

After that nothing is traced until a block, a lamp or the sun changes.

- **Always the same result.** Each step waits for the same step of the sections around it, so the order in which sections are finished makes no difference and there are no seams. Directions depend only on the place in the world. Standing still gives identical pictures.
- **A sealed room stays dark.** Rays end at walls, and texels under the foot of a wall are left out.
- **Plants don't stop bounced light.** They are in structures of their own that these rays leave out. Before that, a ray across a meadow met dozens of blades of grass and took ten times as long.
- **What still uses the volume:** plants, water, glass, particles and block entities, faces further than 64 blocks (blended from 48), and faces whose light isn't ready yet. That is why "Ray Traced" also runs the background thread of "On".
- **Entities** gather light with 64 rays on each of 6 sides per frame, and follow it within about a tenth of a second. It is added in a pass over the models collected for entity shadows. With entity shadows off they are lit like with "On".

Files: `rt/TracedSurfaces.kt` (which faces, in which order), `rt/SurfaceTracer.kt` (draws), `rt/RayPace.kt` and `rt/RayTimer.kt` (budget), `rt/SectionSurfaces.java` (faces of a section), `ambient/TracedIllumination.kt`, `ambient/EntityIllumination.kt`, and the shaders in `traced_surfaces/` and `entity_illumination/`. How it shares the ray tracing code with the shadows is in [RT-DESIGN.md](../RT-DESIGN.md#global-illumination).

### Budget

The time the graphics card takes per ray is measured, and sets how many are sent in the next frame: 12 % of the frame and at most 2 ms. While a change to a block waits to be shown it is 25 % and at most 4 ms, and while only the sun has moved on 7 % and at most 1.2 ms. Slower cards take longer to finish, not longer per frame. At least 20,000 rays are sent, which is the only part that doesn't adapt. A new step of the sun waits until everything is done for the last one, so that slow cards get to the end as well.

### Cost

Measured on a Radeon RX 9070 XT with Vulkan at 1920x1080, with no other test client running. Time of the graphics card for the main pass and all that is prepared before it, average of 3 rounds in the built scenes (`ambient-traced-bench`, up to 260 frames a second) and one in generated land (`ambient-traced-terrain`, 60 frames a second, render distance 8).

| Scene | Off | On | Ray Traced |
|---|---|---|---|
| Cave, standing | 0.13 ms | 0.14 ms | 0.17 ms |
| Sunlit room, standing | 0.06 ms | 0.07 ms | 0.11 ms |
| Field of torches, standing | 0.62 ms | 0.64 ms | 0.66 ms |
| A lamp that changes 5 times a second | 0.08 ms | 0.10 ms | 0.29 ms |
| Meadow, standing, time stopped | 0.22 ms | 0.26 ms | 0.30 ms |
| Meadow, 30 seconds of daylight | 0.28 ms | 0.29 ms | 0.66 ms |
| Hollow underground in generated land, standing | 0.43 ms | 0.45 ms | 0.52 ms |
| Flying over generated land | 0.21 ms | 0.22 ms | 0.60 ms |

Compare within a row only. The card's clock differs between runs, and with it all three numbers. An earlier run of the daylight row gave 0.31, 0.31 and 0.89 ms.

- With a lamp changing 5 times a second the slowest 1 % of frames took 5.7 to 6.8 ms, against 4.7 to 5.3 ms with Off or On. While flying over generated land they took 24 ms against 18 ms, mostly for getting new sections ready on the processor.
- A change shows after 7 ticks in the test scene, and after 2 with "On". Until then the old light stays. In generated land everything in range is final after 7 to 11 seconds, and "On" after 2.5 to 3.
- Graphics memory: 70 MB of textures at all times, and 3 MB in the test scenes to 29 MB in generated land for structures and tables. The structures are shared with ray traced shadows. The 16 MB of "On" come on top.
- Sections around the camera are meshed once more on a background thread, about 1 ms each.
- "Off" and "On" do none of this. With both ray tracing settings off, the Vulkan device is made as the game does it.

### Starting and falling back

- The Vulkan device needs its ray tracing features from the start. They are asked for if ray traced shadows **or** this choice are saved in the config file. Chosen in a game that was started without either, it looks like "On" until a restart, and the setting says so.
- With OpenGL, without the extensions, or with `-Dvibrancy.rt.disable=true` the choice reads "Ray Traced (Unavailable)", with the reason in its description, and one line in the log each time it is chosen. The picture is exactly that of "On". The saved setting isn't changed.
- After an error while tracing, "On" takes over in the same frame. Choosing something else and then "Ray Traced" again tries once more.

### Alternatives that were rejected

| Alternative | Why not |
|---|---|
| A few rays per pixel in the terrain shader, as first planned | Too few rays to be free of noise without mixing frames, which flickers or trails. The same rays again in every frame |
| Rays from a grid of points in the air | Same detail as "On", and light leaks through thin walls |
| Mixing results over many frames | Lags behind, and shows as crawling noise after every change |
| Tracing entities per pixel | They move, so nothing could be kept |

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
| Colour of bounced light on entities | With "On" they only get brighter, as the game's light coordinates have no colour. "Ray Traced" has it for entities, not for block entities and particles |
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
- The colour of a surface is the one it has on maps, moved towards grey. Biome colours of grass and leaves are not taken into account. Ray Traced uses the real texture and tint.
- Slabs and stairs only block light and rays on sides they fill completely, like in the game's light engine.
- Ray Traced was only run on one card, a Radeon RX 9070 XT with RADV.
- With Ray Traced, light from the sun moves on in small steps as the sun does. Half of the first new result is mixed with the old one to soften them.
- Areas with more than 167,281 faces in range leave the furthest sections to the volume.
- While lava flows or redstone keeps changing blocks nearby, changes wait for the first result of the ones before. The light there stays at that first result, which can show faint streaks, until it is quiet.
- With Ray Traced, light near a change follows later than with On, see above.
- A place that was left and visited again can differ by up to 3 of 255 from before, because its neighbours arrive in another order. Nothing changes while it is in view.
