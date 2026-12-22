# Hardware ray traced shadows: design

Block lights can take their terrain shadows from the graphics card's ray tracing units instead of shadow maps. The setting is off by default, and shadow maps stay as the fallback. It has to be on when the game starts, see [Asking for the features](#asking-for-the-features). Global illumination has a "Ray Traced" choice that uses the same structures, see [Global illumination](#global-illumination). Every change made for this is listed in [changes/hardware-ray-tracing.md](changes/hardware-ray-tracing.md).

- **It is still not faster than shadow maps**, but on the one card tested most of the extra cost is gone. See [Measured](#measured).
- **What it gives:** shadow edges at the resolution of the screen, thin geometry such as grass and leaves without the gaps of a 90 degree map, no shadow bias at the foot of walls, and the colours of several panes of glass behind each other.
- **Tested on one machine only:** AMD RX 9070 XT, RADV (Mesa 26.3.2), Linux.

An earlier prototype (`rt-spike/`, not part of the mod) showed that this was possible. [Differences from the prototype](#differences-from-the-prototype) lists what was dropped and why.

## How it works

`rt/RayQueryProvider` implements `render/LightShadowProvider`, next to `ShadowMapProvider`. The two only differ in one GLSL function, `terrainShadow`. Light selection, limits, colour, falloff, specular, flicker, fog, blending and entity shadows are the same code for both.

1. **Opt-in.** If either setting is on when the game starts, the mod adds one entry to `VulkanFeatureSets.optionalFeatureSets()`: the extensions `VK_KHR_acceleration_structure`, `VK_KHR_ray_query` and `VK_KHR_deferred_host_operations`, and the features `accelerationStructure`, `rayQuery` and `bufferDeviceAddress`. The game enables an optional set only where the device has all of it, so other devices start as usual.
2. **Sections.** The nearest lights, on screen or not, decide which 16x16x16 sections are needed (`SectionSelection`). At most 1024 sections are kept.
3. **Meshing.** `SectionMesher` runs the game's own `SectionCompiler` for them on one background thread.
4. **Structures.** Each section becomes a bottom-level structure with up to two geometries: opaque quads, and quads that need a texture lookup. It is compacted once its final size is known. One top-level structure places the sections, and is rebuilt only when something in it changes.
5. **Shading.** The game's terrain is redrawn per light inside the main render pass, as with shadow maps. The fragment shader looks at the light's shadow map first, and sends one ray from the surface to the light where that leaves doubt.

### Looking at the shadow map first

Most pixels are clearly lit or clearly in shadow, and a ray would only confirm that. `isKnownFromShadowMap` in `ray_query_term.glsl` sorts them out:

- It reads the 4x4 texels around the point and compares each with the plane of the surface, not with a single depth. No bias is needed, and a surface does not shade itself at grazing angles.
- No texel covered means lit, all covered means shadow. Anything in between is an edge and gets a ray. So does everything behind coloured glass or water, as the map only has one layer.
- At the seams between the six faces of a map the texels are taken from the same face.
- The closest thing found also tells how far the ray has to go. It ends just behind that instead of at the light.
- Light that adds less than 3 of 255 to the pixel takes the map's answer even at an edge.
- A map that is waiting to be drawn again is not used. That light gets a ray for every pixel until then.

The maps are the ones the mod keeps anyway, with the same limit of redraws per frame. "Rays Only at Shadow Edges" turns all of this off.

### Which lights are ray traced

`RayBudget` takes the nearest lights up to `rayTracing.maxLights` and `rayTracing.distance`, on screen or not. The rest use their shadow maps. A light that changes sides is drawn with both for half a second.

### The ray

- It only counts faces turned towards the light, as the shadow map raster does. A closed block is hit once instead of twice, and a lamp does not shade itself.
- It starts 0.003 blocks off the surface, because corners in the structure are rounded to 1/1024 block, and ends 0.05 blocks before the light, which is the near plane of the shadow maps.
- Opaque quads end it in hardware. Cutout texels end it from alpha 0.5, as in Sodium's material.
- Translucent quads from alpha 0.1 multiply the light by `mix(texel.rgb, 1, texel.a)`. Every layer counts. Shadow maps only keep the layer nearest to the light.
- Water needs no rule of its own, see below.
- Lookups use the top mip level of the mod's transmission atlas.

### Water

There is one rule for both kinds of shadow. `render/WaterTransmission.java` weakens the water sprites when the transmission atlas is built, and rays read the same atlas. Neither the shader nor the structure knows what water is, and a second rule here would weaken it twice. See [rendering features](changes/render-features.md).

### How the structure reaches the shader

The game cannot bind acceleration structures or storage buffers. GLSL can make an `accelerationStructureEXT` from a 64 bit address, so addresses travel in the push constants. `u_ShadowData` has two of them:

| Part | Address of |
|---|---|
| `xy` | the top-level structure |
| `zw` | a 32 byte record of the light: position relative to the structure's origin, and the address of the section table |

It comes last in the push constants, so the light's own part can grow. Every device has 128 bytes, and a block light uses 80 of them: 64 for the light and 16 for the addresses. No Vulkan pipeline or descriptor set of our own is needed.

`GL_EXT_ray_query` needs `#version 460`, which can stand neither in an `#ifdef` nor in an include. There are two files therefore, `raytraced_light/render.fsh` with version 330 for shadow maps and `render_ray_query.fsh` with 460. Both only include `block_light_surface.glsl`, which has all the code. The second one is never compiled unless ray tracing runs. `LightShadowProvider.fragmentShader` says which one a provider needs.

### Asking for the features

The Vulkan device is made once, when the game starts, and what it can do is fixed from then on. The features are only asked for if `rayTracing.enabled` is on or `globalIllumination.mode` is `ray_traced` in the config file at that moment, because a driver that has trouble with them would otherwise affect players who never use ray tracing. With both off the device is made exactly as without the mod.

- **Order at start:** Fabric runs the mod's entrypoint, which reads the config file, before the game makes the device. `RayTracingSupport.request()` reads the setting when the game asks for its list of optional features.
- **Turned on later:** the choice is saved, shadow maps stay, and the switch's tooltip asks for a restart. `RayTracing.needsRestart()` is true. A device that could not do it anyway shows that reason instead.
- **Turned off:** takes effect at once and frees everything. Turning it on again in the same session needs no restart, as the device still has the features.

### Where the geometry comes from

| Option | Why not, or why |
|---|---|
| Capture while the renderer meshes | Both renderers mesh only what the camera has seen, but shadows need the rest too. Both mesh again when only light levels change |
| Decode Sodium's buffers | The same gaps, and tied to a private format |
| **A `SectionCompiler` run of our own (chosen)** | Needs no Sodium mixin. Only block changes trigger it. It costs duplicate meshing, off the render thread and only near lights |

`OpaqueQuads` then joins solid, whole block faces that lie next to each other in the same plane into rectangles. Only their shape counts, since they stop light whatever their texture. Corners are 16 bit integers and are dropped after the build. Quads that are not solid keep 20 bytes for shading (texture coordinates, tint and kind).

### Lifetime and synchronisation

- The game's memory allocator was created without buffer address support. `DeviceMemory` has a second VMA allocator.
- Everything is released through `VulkanCommandEncoder.queueForDestroy`, which runs after the submission that could still use it. Nothing waits for the graphics card, not even when ray tracing is turned off.
- Build commands go into a transient command buffer submitted before the frame's render pass. Barriers cover copy to build, build to build, and build to fragment shader.
- Structures belong to a level and a set of block models, fluid models, block colours and the leaves setting. If any of these is replaced (dimension change, rejoin, resource reload, graphics setting), all sections are made again. Lights use shadow maps until theirs are ready.
- Positions are relative to an origin that moves once the camera is more than 64 blocks away, so that floats stay precise far from the world's centre.

## Fallback to shadow maps

| Case | What happens |
|---|---|
| Setting off | Shadow maps. Everything of ray tracing is freed |
| Turned on in a game that was started with it off | Shadow maps until the game is restarted. One log line with the reason |
| Not supported (OpenGL, missing extension or feature, changed game classes) | Shadow maps. One log line with the reason |
| Exception while starting or updating | Shadow maps from the same frame on. One log line with the stack trace. Turning the setting off and on tries again |
| Single light not ready: still building, next to chunks that are not loaded, or beyond 1024 sections | This light uses a shadow map, next to ray traced ones |
| Light beyond the number or distance chosen by the player | The same |
| Lost graphics device | Not covered. The game does not survive that either |

When ray tracing goes away, the shadow maps of all visible lights are drawn in one frame, ignoring the usual budget. No light goes missing, but with many lights that frame can take noticeably longer.

### For the settings screen

| | |
|---|---|
| `VibrancySettings.hardwareRayTracing` | Boolean, default false. Read at start for the device, and every frame |
| `RayTracing.isAvailable()` | Whether it can be used in this session. Does not change while the game runs |
| `RayTracing.needsRestart()` | Whether only a restart is missing |
| `RayTracing.unavailableReason()` | Text for the player, or null |
| `maxRayTracedLights`, `rayTracedLightDistance`, `raysOnlyAtShadowEdges` | Read every frame |
| `RayTracing.getFailure()` | Why it stopped although supported, or null |

Call all of them on the render thread, after the graphics device exists.

System properties for tests: `vibrancy.rt.disable=true` leaves the Vulkan device as the game makes it, even if the setting is on. `vibrancy.rt.simulateMissing=true` asks for an extension that does not exist.

## Global illumination

What "Ray Traced" does with the light, and what it costs, is in [changes/ambient-light.md](changes/ambient-light.md#ray-traced). This is how it fits into the code here.

- **One scene for both.** `TracedScene` owns the mesher, the structures and `TracedTerrain`, and exists while either feature wants it. Shadows can be off, then `RayQueryProvider` isn't used and lights keep their shadow maps.
- **More sections.** The structure also holds everything up to 5 sections from the camera to the sides and 3 up and down. These don't count towards the 1024 sections for lights.
- **Faces.** `SectionSurfaces` finds the faces of a section in the same mesh. They go into one more buffer per section, whose address is in the section's record (`TracedSection.surfaces`), so a ray that hits something finds the page with that surface's light.
- **Plants apart.** With global illumination on, quads that no surface comes from (grass, flowers, torches) go into a second structure per section with `MASK_PLANTS`. Shadow rays look for both masks, bounced light only for `MASK_TERRAIN`.
- **No compute shaders.** The game's API has none, so the light is worked out by drawing one small rectangle per face into textures, before the game's main pass. Addresses are push constants, as for shadows. `DeviceCopies` has the buffers written each frame.
- **Failure.** An exception in either feature stops the scene for both.

## Entities

Entities and block entities keep their shadows from `EntityShadowMaps` with both providers. Terrain and entity shadows are multiplied in `shadow_term.glsl`.

To ray trace them later:

1. Take the geometry `EntityShadowMaps` already collects each frame for entities near lights.
2. Build one bottom-level structure from it per frame, with fast build instead of fast trace flags and without compaction. Refitting is not possible in general, since entities come and go.
3. Add it to the top-level structure with `AccelerationStructures.MASK_ENTITIES`, which is reserved for this. The top-level structure then has to be rebuilt every frame as well.
4. Trace with both masks and return true from `LightShadowProvider.hasEntityShadows`. `BlockLightRenderer` then stops drawing entity shadow maps.
5. Give an entity's quads their own texture lookup. Entity textures are separate files, not in the block atlas, and the game has no bindless textures. Treating entities as opaque is the simple first step, but gives square shadows for cutout models.

A setting should let the player choose between maps and rays for entities. The cost of the builds per frame is not known.

## Game internals used

No Sodium class is patched, and nothing in `rt/` calls Sodium. All mixins are in `vibrancy_rt.mixins.json`.

| Class and member | Use | How |
|---|---|---|
| `VulkanFeatureSets.optionalFeatureSets()` | Add the feature set | `VulkanFeatureSetsMixin`, return value |
| `FrontendGpuDevice.backend` | Reach the Vulkan device | `FrontendGpuDeviceAccessor` |
| `VulkanDevice.enabledFeatures` | See if the set was enabled | `VulkanDeviceAccessor` |
| `LevelExtractor.setBlockDirty(BlockPos, BlockState, BlockState)`, at its call of `setBlocksDirty(IIIIII)` | Block changes that look different | `LevelExtractorMixin` |
| `FeatureSet`, `VulkanFeature`, `VulkanPNextStruct`, `VulkanUtils.enumerateExtensions` | Describe the feature set, name what is missing | Called |
| `VulkanDevice.vkDevice()`, `createCommandEncoder()` | Vulkan handles | Called |
| `VulkanCommandEncoder.allocateAndBeginTransientCommandBuffer`, `execute`, `queueForDestroy` | Builds and release | Called |
| `SectionCompiler.compile`, `RenderRegionCache.createRegion`, `SectionBufferBuilderPack` | Meshing | Called |
| `MeshData` in the terrain vertex format, `ChunkSectionLayer` | Decoded in `SectionMesh` | Called |
| `ModelManager.getBlockStateModelSet`, `getFluidStateModelSet`, `Minecraft.getBlockColors` | Models, and noticing that they were replaced | Called |

Check first after a game update: the terrain vertex format (`SectionMesh.decode`), then `setBlockDirty`. All four mixins are required, so a missing target stops the game at start with a clear message.

## Measured

Conditions: RX 9070 XT, Vulkan, 1920x1080, Xvfb, render distance 8, sky light off, no other game or build running. Before is commit `745034cb`. The two builds ran in turns in one session, each with several rounds of about 3 seconds a row (`bench-before-c`, `bench-after-c`, `bench-before-d`, `bench-after-d`).

Time the graphics card needs for the main render pass, mean of all rounds with the range. Without block light it is 0.05 ms.

| | Three lights close up | 81 overlapping lights |
|---|---|---|
| Shadow maps, before | 0.227 ms (0.226 to 0.227) | 1.138 ms (1.130 to 1.144) |
| Shadow maps, after | 0.227 ms (0.226 to 0.228) | 1.092 ms (0.979 to 1.146) |
| Ray tracing, before | 0.938 ms (0.923 to 0.947) | 2.385 ms (2.343 to 2.428) |
| After, all lights and a ray for every pixel | 0.837 ms (0.672 to 0.964) | 1.851 ms (1.734 to 1.959) |
| After, 32 lights and 48 blocks, a ray for every pixel | 0.829 ms (0.670 to 0.960) | 1.593 ms (1.381 to 1.737) |
| After, all lights, rays only at edges | 0.373 ms (0.372 to 0.374) | 1.477 ms (1.143 to 1.706) |
| **After, defaults** (32 lights, 48 blocks, only edges) | **0.373 ms** (0.372 to 0.374) | **1.277 ms** (1.062 to 1.517) |
| After, low (8 lights, 24 blocks, only edges) | 0.373 ms (0.372 to 0.374) | 1.105 ms (0.968 to 1.296) |

Average time of a whole frame in the same runs:

| | Three lights close up | 81 overlapping lights |
|---|---|---|
| Shadow maps, after | 2.21 ms (2.11 to 2.41) | 3.16 ms (2.74 to 3.37) |
| Ray tracing, before | 2.92 ms (2.83 to 3.08) | 4.54 ms (4.47 to 4.62) |
| After, defaults | 2.29 ms (2.24 to 2.35) | 3.27 ms (2.86 to 3.69) |
| After, low | 2.30 ms (2.24 to 2.34) | 3.06 ms (2.73 to 3.49) |

**The wide ranges with 81 lights are two states, not noise.** After some minutes in one run the card draws the same scene faster, and mostly stays that way. Why is not known. It is not the build: with more rounds the old one does it too (`bench-before-long`). Compared within one state, with the earlier runs of the same builds (`bench-before-a`, `-b`, `bench-after-a`, `-b`) included:

| 81 lights | Slower state | Faster state |
|---|---|---|
| Shadow maps | 1.14 ms | 0.83 to 1.01 ms |
| Ray tracing, before | 2.34 to 2.65 ms | 2.33 to 2.37 ms |
| Ray tracing, defaults | 1.42 to 1.52 ms | 1.03 to 1.15 ms |

So with defaults ray tracing costs about 0.15 ms more than shadow maps with three lights, 0.71 ms before. With 81 lights it is 0.1 to 0.4 ms more, 1.2 to 1.5 ms before. The lights stand still in these scenes, which suits shadow maps: they are drawn once and then reused. Many block changes near lights were not measured.

**Each step on its own**, all lights ray traced, GPU time with three lights. The 81 lights were too uneven between runs to tell single steps apart.

| Step | Three lights |
|---|---|
| Before | 0.93 ms |
| Rays only where the shadow map leaves doubt | 0.571 ms |
| Simpler comparison, and no rays along the seams of the six faces | 0.494 ms |
| Ray ends behind the closest thing in the map | 0.437 ms |
| Solid faces joined | 0.421 ms |
| No rays for light under 3 of 255 | 0.376 ms |

**Memory** of the structures after compaction:

| Scene | Before | After |
|---|---|---|
| Three lights | 6,516 quads, 374 KB, and 127 KB for shading | 196 quads, 19 KB, and less than 1 KB |
| 32 of the 81 lights | 11,948 quads, 728 KB, and 233 KB | 845 quads, 63 KB, and 3 KB |

- These scenes are flat. Hills, trees and grass have fewer faces that can be joined. In generated land a section took 47 to 97 KB before, and has not been measured again. The limit of 1024 sections meant 50 to 130 MB then, and means less now.
- Shadow maps are kept as without ray tracing, about 0.5 MB a light and twice that with coloured glass or water near it. They need no extra redraws. With "Rays Only at Shadow Edges" off, ray traced lights have none.
- Before the change, use was the same after moving 400, 800, 1200 and 1600 blocks, and 213 KB remained without lights.
- Meshing took 0.5 to 9 ms per section on the background thread.

### How much the picture changes

Pictures with rays only at edges against a ray for every pixel, at four times the light strength and 854x480 (`fz-rt`, `q5-terrain`). Counted are pixels that differ by more than 8 of 255.

| Scene | Pixels | Largest difference |
|---|---|---|
| Blocks, glass, plants, the Nether and the End | 0 to 56 | 57, at shadow edges |
| Leaves with fast graphics | 122 | 27 |
| Water and a lake | 332 and 688 | 30, mostly the animated water |
| Field of grass on generated land | 454, which is 0.11 % | 71 |

Flames and smoke of torches move between two pictures and differ by up to 253, which says nothing about shadows. The worst places were looked at to make sure that this is all they are.

Shadow maps differ from rays in thousands of pixels in the same scenes, by up to 255.

### Compared with shadow maps

Pictures of the same scene with both providers, at four times the light strength, differ by 0.3 to 2.5 of 255 on average. The visible differences:

- Edges of shadows, most of all of grass and leaves.
- Shadow maps show a dotted line at the foot of walls. Ray tracing does not.
- Water was brighter with the separate rule used at that time. With the shared rule, see the merged results in [the change record](changes/hardware-ray-tracing.md#tests).
- Light through two panes of glass has both colours. Shadow maps have one.
- Tinted light is up to about 8 of 255 lighter with ray tracing. The cause is not known.

### Tried and not kept

GPU time of the main pass, three lights and 81 lights, all of them ray traced.

| Idea | Result |
|---|---|
| 2x2 texels instead of 4x4 when looking at the shadow map | Hardly cheaper, and 1887 instead of 419 differing pixels in a field of grass |
| 2x2 texels only for faint light | 0.377 and 1.70 ms against 0.376 and 1.63. No gain |
| One structure for 2x2x2 sections | 3 % faster with three lights, no gain with 81. Every block change would rebuild eight times as much |
| Separate structures or masks for leaves and grass | Not built. Treating every quad as solid, which is more than this could ever save, only gained 0.04 ms with three lights |
| Other build flags | Both levels already prefer fast tracing, and sections were already compacted |

## Keeping traced shadows

Upstream's 4.3.8 by The Typhothanian traced its rays in software and kept the result per light. A design like that was worked out for hardware rays, and not built.

**How 4.3.8 does it.** Each light has a mesh of the faces it reaches, and each face a rectangle of a small texture, one texel per texel of the block's texture. A block change makes the mesh again in the background and traces every texel once, against every quad of the light. Drawing then only reads that texture. Entities have a second texture, traced every frame.

**How it would look here.**

| Part | Design |
|---|---|
| Data | A page of 16x16 texels per lit block face, in one shared RGBA8 atlas. Colour is the light let through. A table per light goes from block position and face to a page |
| Finding the page | Sodium's vertices have no room for it. The shader would look up the table with position and normal, which needs a buffer texture or an address as with the structure |
| Tracing | A pass over the new pages with the ray query of today, 256 rays a face |
| Memory | 1 KB a face. A light of radius 15 on open flat ground reaches about 700 faces, so 0.7 MB. Rooms, caves and hills have several times that. A shadow map takes 0.5 MB |
| When it is thrown away | A block change in reach of the light, a section meshed again, a light moved or removed, new block models or textures, a new origin of the structure |
| What a change costs | All faces of every light that reaches the changed block, since its shadow can fall on any of them. 700 faces are 180,000 rays a light, times all overlapping lights |
| Not covered | Entities, water, grass and everything else that is not a whole block face. These still need today's rays. Packs above 16 texels a block need larger pages, four times the memory at 32 |

**What it could save.** Only the part that rays cost on top of shadow maps, since the surface still has to be drawn for every light and the lookup in the table costs about as much as one in a shadow map. With default settings that is about 0.15 ms with three lights and 0.1 to 0.4 ms with 81.

**Why not.** Rays were so slow in software that keeping them was the only way. Now only shadow edges cost a ray. The cache would add a second way of drawing, more memory and a peak whenever a block changes, for a gain that is at best the small difference left. Drawing all lights of a section in one pass would save more, and shadow maps would gain from it too.

## Validation layer

The Khronos layer was run with core and synchronisation checks (`rt-valid`). It reported nothing. The run covers twenty switches of the setting, a resource reload, the leaves setting, the Nether and the End, travel, the edge of the loaded chunks, leaving and joining a world, and a forced failure with recovery.

- It leaves out the game's improved transparency mode. The layer rejects a render pass of the game itself there (`LevelRenderer.executeOit`, VUID-VkRenderPassCreateInfo2-None-10916) and the game then crashes. Without the layer the mode works with ray tracing.
- The layer does not see everything a shader reads through an address. No message is not proof for those reads.
- In the prototype, removing the barriers on purpose made it report hazards, so the synchronisation checks do work on this kind of code.

## Costs kept down

- **Only sections near lights** are meshed and kept. Memory follows lit places, not render distance.
- **Compaction** saves 60 to 75 % of the structures for one copy per section.
- **Only changed sections are rebuilt.** The hook is not reached by changes of light level. Changes to a block at a section's edge include the neighbour.
- **Limits per frame:** 8 meshes waiting and 8 builds. Changed sections come first, then those nearest to a light.
- **No smooth lighting while meshing.** It is the slowest part and only changes vertex colours.
- **Unused sections stay for 10 seconds,** so stepping back is free. Scratch memory goes after 5 seconds without a build.
- **Rebuild, not refit.** Block changes add and remove quads, which a refit cannot do.
- **Few rays:** none for faces turned away, beyond the light's radius, on transparent texels, for light too faint to store or already stopped by an entity, and since the map is looked at first, none away from shadow edges.
- **Cheap rays:** solid faces end them in hardware, faces turned away from the light are skipped, and both levels of the structure are built for fast tracing.
- **Few pixels:** a light is only drawn on its rectangle of the screen and on the sections it reaches.

Not built:

| Idea | State |
|---|---|
| Light lists per screen tile | No longer applies. The prototype went through all lights for every pixel of the screen. The mod draws each light only on its own rectangle of the screen and its own sections |
| Tracing on change and keeping the result | Worked out, not built. See [Keeping traced shadows](#keeping-traced-shadows) |
| All lights of a section in one pass | Would save drawing the surface once per light, for both providers. Needs the shadow maps in one array and a list of lights per section. It is the largest cost left with many lights, and a rework of the renderer |
| Half resolution shadows with a depth-aware upscale | Would soften texel edges. Only as an option |
| Sky light | Still uses its shadow map. With ray traced global illumination everything near the camera is in the structure, but not what casts long shadows from far away |

## Differences from the prototype

| Prototype | Now |
|---|---|
| Full screen pass between solid and translucent terrain. Split the game's main pass through mixins into `GameRenderer`, `LevelRenderer.lambda$addMainPass$0` and `FrontendRenderPass` | Uses the mod's light drawing inside the game's pass. Those three mixins are gone |
| Found the visible surface with a very short ray around the depth buffer's point | The terrain itself is redrawn, so position, normal and texture are exact |
| Thin line of misread pixels where geometry meets, visible in the normals view | Gone together with that lookup |
| Entities lit in flat grey, without shadows | Lit and shadowed like with shadow maps |
| Assumed 16 pixels per block | Same texel alignment as the shadow maps |
| Water as strong as stained glass | The rule of the shadow maps, a quarter of that |
| Lights beyond the limit were dropped | They use shadow maps |

## Platform risks

Only the first row has been tested. The rest is an expectation and needs real machines. The code looks at extensions, features and limits, never at the vendor or the operating system.

| Platform | Expectation |
|---|---|
| Linux, AMD RDNA 4, RADV | Works |
| Linux, other AMD, Nvidia, Intel Arc | Should work where the driver offers ray queries. RDNA 2 will be slower, most of all with leaves and glass |
| Windows, AMD RX 6000 and newer | Same extensions. AMD's own driver has a different shader compiler, which is the main risk |
| Windows, Nvidia RTX and Intel Arc | As above |
| Nvidia GTX 10 and 16 | Some drivers offer the extensions without the hardware. Detection may say yes on a card that is far too slow. This is one reason for being off by default |
| Integrated GPUs with ray queries | Supported on paper. Expect it to be too slow for many lights |
| Steam Deck and similar | As above |
| macOS (MoltenVK) | Plan on no ray queries, so shadow maps |
| OpenGL, any system | Shadow maps. Tested |

A driver that crashes or hangs cannot be caught. If the game no longer starts, set `rayTracing.enabled` to false in `config/vibrancy_vulkanized.json`, or start with `-Dvibrancy.rt.disable=true`.

## Repeating the runs

Build with `./gradlew build clientqaJar`, then run `qa/run_client.py <label> <scenario>`. Results go to `qa/runs/<label>/`, which Git ignores. Add `--setting rayTracing.enabled=true`, or the device is made without ray queries. Only `rt-restart` goes without.

| Scenario | Purpose |
|---|---|
| `rt` | Everything in this document except frame times. `--validation --layer-path DIR --prop skipImprovedTransparency=true` for the validation layer |
| `rt-terrain` | Generated land in several places |
| `rt-bench` | Frame times. Add `--size 1920x1080 --distance 8 --max-fps 260`. `--prop rounds=N` sets the rounds, `--prop budget=NAME` picks one set of limits |
| `rt-budget` | The limits for ray traced lights, and changing from one side to the other |
| `rt-plants` | Grass and flowers |
| `rt-restart` | Turning it on in a game that was started with it off |
| `ambient-traced` | Global illumination with rays: pictures, stability, changes, failure. Add `--setting globalIllumination.mode='"ray_traced"'`. Without it, or with OpenGL, it checks the fallback |
| `ambient-traced-bench`, `ambient-traced-terrain` | What that costs, in built scenes and in generated land |
| `rt-rejected` | A driver that rejects only the entity shader with rays: everything falls back to shadow maps. Add `--pack qa/broken_entity_rays` |
| `timing` | Processor and graphics card time side by side for the main settings, with a recording of what the processor does. Start it with `qa/timing.sh <label>`, which writes `timing.md` and `profile.md` |
| `rt-unavailable` | Fallback. With `--api opengl --gpu-display`, or `--jvm-prop vibrancy.rt.simulateMissing=true` |
