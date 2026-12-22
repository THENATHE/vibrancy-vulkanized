# Hardware ray traced shadows: design

Block lights can take their terrain shadows from the graphics card's ray tracing units instead of shadow maps. The setting is off by default, and shadow maps stay as the fallback. It has to be on when the game starts, see [Asking for the features](#asking-for-the-features). Every change made for this is listed in [changes/hardware-ray-tracing.md](changes/hardware-ray-tracing.md).

- **It is not faster.** On the one card tested, frames took longer than with shadow maps, clearly so with many overlapping lights. See [Measured](#measured).
- **What it gives:** shadow edges at the resolution of the screen, thin geometry such as grass and leaves without the gaps of a 90 degree map, no shadow bias at the foot of walls, and the colours of several panes of glass behind each other.
- **Tested on one machine only:** AMD RX 9070 XT, RADV (Mesa 26.3.2), Linux.

An earlier prototype (`rt-spike/`, not part of the mod) showed that this was possible. [Differences from the prototype](#differences-from-the-prototype) lists what was dropped and why.

## How it works

`rt/RayQueryProvider` implements `render/LightShadowProvider`, next to `ShadowMapProvider`. The two only differ in one GLSL function, `terrainShadow`. Light selection, limits, colour, falloff, specular, flicker, fog, blending and entity shadows are the same code for both.

1. **Opt-in.** If the setting is on when the game starts, the mod adds one entry to `VulkanFeatureSets.optionalFeatureSets()`: the extensions `VK_KHR_acceleration_structure`, `VK_KHR_ray_query` and `VK_KHR_deferred_host_operations`, and the features `accelerationStructure`, `rayQuery` and `bufferDeviceAddress`. The game enables an optional set only where the device has all of it, so other devices start as usual.
2. **Sections.** The nearest lights, on screen or not, decide which 16x16x16 sections are needed (`SectionSelection`). At most 1024 sections are kept.
3. **Meshing.** `SectionMesher` runs the game's own `SectionCompiler` for them on one background thread.
4. **Structures.** Each section becomes a bottom-level structure with up to two geometries: opaque quads, and quads that need a texture lookup. It is compacted once its final size is known. One top-level structure places the sections, and is rebuilt only when something in it changes.
5. **Shading.** The game's terrain is redrawn per light inside the main render pass, as with shadow maps. The fragment shader sends one ray from the surface to the light.

### The ray

- It only counts faces turned towards the light, as the shadow map raster does. A closed block is hit once instead of twice, and a lamp does not shade itself.
- It starts 0.003 blocks off the surface, because corners in the structure are rounded to 1/1024 block, and ends 0.05 blocks before the light, which is the near plane of the shadow maps.
- Opaque quads end it in hardware. Cutout texels end it from alpha 0.5, as in Sodium's material.
- Translucent quads from alpha 0.1 multiply the light by `mix(texel.rgb, 1, texel.a)`. Every layer counts. Shadow maps only keep the layer nearest to the light.
- Water needs no rule of its own, see below.
- Lookups use the top mip level of the mod's transmission atlas.

### Water

There is one rule for both kinds of shadow. `render/WaterTransmission.kt` weakens the water sprites when the transmission atlas is built, and rays read the same atlas. Neither the shader nor the structure knows what water is, and a second rule here would weaken it twice. See [rendering features](changes/render-features.md).

### How the structure reaches the shader

The game cannot bind acceleration structures or storage buffers. GLSL can make an `accelerationStructureEXT` from a 64 bit address, so addresses travel in the push constants. `u_ShadowData` has two of them:

| Part | Address of |
|---|---|
| `xy` | the top-level structure |
| `zw` | a 32 byte record of the light: position relative to the structure's origin, and the address of the section table |

It comes last in the push constants, so the light's own part can grow. Every device has 128 bytes, and a block light uses 80 of them: 64 for the light and 16 for the addresses. No Vulkan pipeline or descriptor set of our own is needed.

`GL_EXT_ray_query` needs `#version 460`, which can stand neither in an `#ifdef` nor in an include. There are two files therefore, `raytraced_light/render.fsh` with version 330 for shadow maps and `render_ray_query.fsh` with 460. Both only include `block_light_surface.glsl`, which has all the code. The second one is never compiled unless ray tracing runs. `LightShadowProvider.fragmentShader` says which one a provider needs.

### Asking for the features

The Vulkan device is made once, when the game starts, and what it can do is fixed from then on. The features are only asked for if `rayTracing.enabled` is on in the config file at that moment, because a driver that has trouble with them would otherwise affect players who never use ray tracing. With the setting off the device is made exactly as without the mod.

- **Order at start:** Fabric runs the mod's entrypoint, which reads the config file, before the game makes the device. `RayTracingSupport.request()` reads the setting when the game asks for its list of optional features.
- **Turned on later:** the choice is saved, shadow maps stay, and the switch's tooltip asks for a restart. `RayTracing.needsRestart` is true. A device that could not do it anyway shows that reason instead.
- **Turned off:** takes effect at once and frees everything. Turning it on again in the same session needs no restart, as the device still has the features.

### Where the geometry comes from

| Option | Why not, or why |
|---|---|
| Capture while the renderer meshes | Both renderers mesh only what the camera has seen, but shadows need the rest too. Both mesh again when only light levels change |
| Decode Sodium's buffers | The same gaps, and tied to a private format |
| **A `SectionCompiler` run of our own (chosen)** | Needs no Sodium mixin. Only block changes trigger it. It costs duplicate meshing, off the render thread and only near lights |

A quad takes 20 bytes for shading (texture coordinates, tint and kind). Its corners are 16 bit integers and are dropped after the build.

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
| Lost graphics device | Not covered. The game does not survive that either |

When ray tracing goes away, the shadow maps of all visible lights are drawn in one frame, ignoring the usual budget. No light goes missing, but with many lights that frame can take noticeably longer.

### For the settings screen

| | |
|---|---|
| `VibrancySettings.hardwareRayTracing` | Boolean, default false. Read at start for the device, and every frame |
| `RayTracing.isAvailable()` | Whether it can be used in this session. Does not change while the game runs |
| `RayTracing.needsRestart` | Whether only a restart is missing |
| `RayTracing.unavailableReason()` | Text for the player, or null |
| `RayTracing.failure` | Why it stopped although supported, or null |

Call all of them on the render thread, after the graphics device exists.

System properties for tests: `vibrancy.rt.disable=true` leaves the Vulkan device as the game makes it, even if the setting is on. `vibrancy.rt.simulateMissing=true` asks for an extension that does not exist.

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

Conditions: RX 9070 XT, Vulkan, 1920x1080, Xvfb, render distance 8, sky light off. Three rounds in one session, each round going through all rows, about 5 seconds a row. Other programs kept the processor busy at the same time (load average about 12), and rounds of the same row differ by up to a factor of two. Take these as a rough picture.

Average frame time, mean of three rounds, with the range (`rt-bench-after`):

| | No block light | Shadow maps | Ray tracing |
|---|---|---|---|
| Three lights close up | 2.73 ms (1.86 to 4.09) | 2.58 ms (2.38 to 2.69) | 3.37 ms (2.95 to 4.07) |
| 81 overlapping lights | 2.07 ms (1.94 to 2.28) | 3.29 ms (3.16 to 3.47) | 6.10 ms (5.73 to 6.37) |

So 81 lights add about 1.2 ms with shadow maps and about 4.0 ms with ray tracing. The lights stand still there, which suits shadow maps: they are drawn once and then reused. Many block changes near lights would cost shadow maps more, but that was not measured.

**Skipping faint light.** Both providers now skip the shadow lookup where the light would add less than half a step of an 8 bit colour. The same scene with 81 lights, run once before and once after:

| | Before (`rt-bench-before`) | After (`rt-bench-after`) |
|---|---|---|
| No block light, not affected | 2.29 ms | 2.07 ms |
| Shadow maps | 3.94 ms (3.39 to 4.33) | 3.29 ms (3.16 to 3.47) |
| Ray tracing | 8.09 ms (6.58 to 9.60) | 6.10 ms (5.73 to 6.37) |

Part of the difference is noise, as the unaffected row shows. With three lights ray tracing showed no gain.

**Memory** at rest. "All" includes shared and upload buffers.

| Scene | Sections | Quads | Structures, before and after compaction | Shading | All |
|---|---|---|---|---|---|
| One torch, flat world | 7 | 3,809 | 841 KB, 230 KB | 74 KB | 518 KB |
| 81 torches, flat world | 34 | 18,178 | 4,015 KB, 1,057 KB | 355 KB | 2,421 KB |
| 24 torches, generated coast | 31 | 29,618 | 6,532 KB, 2,433 KB | 578 KB | 4,356 KB |

- The use was the same after moving 400, 800, 1200 and 1600 blocks. Without lights 213 KB remain.
- A section of generated land took 47 to 97 KB in the places tried, and about 125 KB in a denser scene of the prototype. The limit of 1024 sections therefore means roughly 50 to 130 MB.
- Meshing took 0.6 to 9 ms per section on the background thread.

### Compared with shadow maps

Pictures of the same scene with both providers, at four times the light strength, differ by 0.3 to 2.5 of 255 on average. The visible differences:

- Edges of shadows, most of all of grass and leaves.
- Shadow maps show a dotted line at the foot of walls. Ray tracing does not.
- Water was brighter with the separate rule used at that time. With the shared rule, see the merged results in [the change record](changes/hardware-ray-tracing.md#tests).
- Light through two panes of glass has both colours. Shadow maps have one.
- Tinted light is up to about 8 of 255 lighter with ray tracing. The cause is not known.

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

Not built:

| Idea | State |
|---|---|
| Light lists per screen tile | No longer applies. The prototype went through all lights for every pixel of the screen. The mod draws each light only on its own rectangle of the screen and its own sections |
| Merging flat opaque quads | Possible now that the structure is not used to find the visible surface. Fewer triangles, but the gain is not known |
| Half resolution shadows with a depth-aware upscale | Would soften texel edges. Only as an option |
| Fewer lights or a shorter distance for ray tracing than for maps | Simple, and would limit the cost in dense scenes. Needs a decision on the look |
| Sky light | Still uses its shadow map. The nearest lights decide what is in the structure, and the sun needs everything around the camera |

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
| `rt-bench` | Frame times. Add `--size 1920x1080 --distance 8 --max-fps 260` |
| `rt-restart` | Turning it on in a game that was started with it off |
| `rt-unavailable` | Fallback. With `--api opengl --gpu-display`, or `--jvm-prop vibrancy.rt.simulateMissing=true` |
