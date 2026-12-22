# Hardware ray traced shadows for block lights

This record covers an optional second way to work out the terrain shadows of block lights, with the ray tracing units of the graphics card. It is off by default, and only asks the graphics driver for anything if it is on when the game starts. Shadow maps, described in [port-26.4.md](port-26.4.md), stay the default and the fallback. How it works, measurements and platform notes are in [RT-DESIGN.md](../RT-DESIGN.md).

- Upstream base: `b71936c5` (branch `v6`, tag `upstream-v6-base-2026-12-21`)
- Fork commits: `4cf939fd`..`b190eb0b` on top of `411cad9b`, and the merge with settings and rendering features
- State: works on the one machine it was tested on (Linux, AMD RX 9070 XT, RADV). Slower than shadow maps there

Upstream has no hardware ray tracing. Its "raytraced lights" use shadow maps in v6.

"New package" is `com/thenathe/vibrancyvulkanized/`, "upstream package" is `net/typho/vibrancy/`. Kotlin is under `src/main/kotlin/`, Java under `src/main/java/`.

## Added

| File | Purpose |
|---|---|
| `rt/RayTracing.kt` | Follows the setting, starts and stops, falls back after a failure. What a settings screen calls |
| `rt/RayQueryProvider.kt` | The `LightShadowProvider` |
| `rt/TracedTerrain.kt` | Which sections exist, when they are made again, which lights are ready |
| `rt/SectionSelection.kt` | Sections a light reaches, and the limit. No game state, unit tested |
| `rt/LightRecord.kt` | Layout of a light in graphics memory |
| `rt/RayTracingSupport.java` | Detection, and the reason if it is not available |
| `rt/SectionMesher.java`, `rt/SectionMesh.java` | Terrain as quads, made on a background thread |
| `rt/AccelerationStructures.java` | Builds, compaction, release |
| `rt/DeviceMemory.java` | Vulkan memory with buffer addresses |
| `rt/mixin/` | See the list below |
| `vibrancy_rt.mixins.json` | Mixins of this part, apart from the others |
| `shaders/include/ray_query_term.glsl` | `terrainShadow` with a ray query |
| `shaders/raytraced_light/render_ray_query.fsh` | Fragment shader with the GLSL version and extensions that ray queries need |
| `config/HardwareRayTracing.kt` | What the config screen says: not available, needs a restart, or stopped working |
| `src/test/kotlin/.../rt/` | 9 unit tests: section selection, packing |
| `src/clientqa/java/.../qa/RayTracingQa.java` | Scenarios `rt`, `rt-terrain`, `rt-bench`, `rt-unavailable`, `rt-restart` |

Setting: `rayTracing.enabled`, `VibrancySettings.hardwareRayTracing`, Boolean, default false.

| When the game starts | Change while it runs | Effect |
|---|---|---|
| Off | | The Vulkan device is made exactly as without the mod |
| Off | Turned on | Saved. The tooltip asks for a restart, shadow maps stay until then |
| On | Turned off | At once |
| On | Turned off and on again | At once, and another try after a failure |

`-Dvibrancy.rt.disable=true` keeps the device untouched even if the setting is on.

## Changed

| File | Change |
|---|---|
| `render/BlockLightRenderer.kt` (new package) | Always keeps the shadow maps, and chooses the provider for each light. The setter for replacing the provider is gone, `RayTracing` decides |
| `render/LightShadowProvider.kt` | `hasEntityShadows`, so that a later provider can take over entity shadows |
| `render/ShadowMapProvider.kt` | `catchUp` draws the maps of all visible lights at once after ray tracing went away. `retain` frees maps that are not needed |
| `storage/RaytracedLight.kt`, `storage/BlockLightStorage.kt` (upstream package) | Take the provider of the light. A changed block invalidates both providers |
| `debug/VibrancyDebugInfo.kt` | One line about ray tracing |
| `Vibrancy.kt` | Calls `RayTracing.init()` |
| `shaders/raytraced_light/render.fsh` | Its code moved to `shaders/include/block_light_surface.glsl`, which the ray query version includes as well. No shadow lookup for light too faint to see, **which affects shadow maps too**. Still version 330 |
| `render/LightPipelines.kt` | Takes the fragment shader from the provider |
| `config/Setting.kt` | A switch can add a notice to its tooltip |
| `shaders/include/shadow_term.glsl` | Includes the ray query variant under its define |
| `fabric.mod.json` | Second mixin file |
| `qa/run_client.py` | `--jvm-prop`, `--setting` |

## Game and Sodium internals

Sodium: none added. No Sodium class is patched or called in `rt/`, and none of its code was copied. The alpha limits 0.5 and 0.1 are the same as in its materials, so that both kinds of shadow agree.

Patched game classes:

| Class and member | Mixin | Purpose |
|---|---|---|
| `com.mojang.renderpearl.backend.vulkan.VulkanFeatureSets.optionalFeatureSets()` | `VulkanFeatureSetsMixin`, return value | Asks for ray queries where the device has them, if the setting is on |
| `com.mojang.renderpearl.frontend.FrontendGpuDevice.backend` | `FrontendGpuDeviceAccessor` | Reach the Vulkan device |
| `com.mojang.renderpearl.backend.vulkan.VulkanDevice.enabledFeatures` | `VulkanDeviceAccessor` | See whether the features were enabled |
| `net.minecraft.client.renderer.extract.LevelExtractor.setBlockDirty(BlockPos, BlockState, BlockState)`, at its call of `setBlocksDirty(IIIIII)` | `LevelExtractorMixin` | Block changes that look different |

Called, not patched:

| Class | Members |
|---|---|
| `VulkanDevice` | `vkDevice`, `createCommandEncoder` |
| `VulkanCommandEncoder` | `allocateAndBeginTransientCommandBuffer`, `execute`, `queueForDestroy` |
| `FeatureSet`, `VulkanFeature`, `VulkanPNextStruct`, `VulkanUtils` | Constructors, `unsupportedExtensions`, `unsupportedFeatures`, `enumerateExtensions` |
| `SectionCompiler`, `RenderRegionCache`, `SectionBufferBuilderPack` | `compile`, `createRegion`, `discardAll` |
| `MeshData`, `ChunkSectionLayer` | Read by `SectionMesh`, which depends on the terrain vertex format of 26.4 |
| `ModelManager`, `Minecraft` | `getBlockStateModelSet`, `getFluidStateModelSet`, `getBlockColors` |

Fabric API: `ClientChunkEvents.CHUNK_LOAD`.

The prototype's mixins into `GameRenderer`, `LevelRenderer.lambda$addMainPass$0` and `FrontendRenderPass` were not taken over. The mod draws lights inside the game's own pass and does not need them.

## Adopted from 4.3.8

| What | How |
|---|---|
| Light through translucent blocks, `mix(colour, 1, alpha)` | The same rule as in the mod's shadow maps, which follow 4.3.8 by The Typhothanian. Ray tracing applies it to every layer |

Everything else in `rt/` is new. No dependency was added.

## Removed or deferred

| What | State |
|---|---|
| Ray traced entity shadows | Deferred. Entities keep shadow maps. `MASK_ENTITIES` and `hasEntityShadows` are reserved for it, and the steps are in RT-DESIGN, "Entities" |
| Sky light | Deferred. Keeps its shadow map |
| Light lists per screen tile | Dropped. They were meant for the prototype's full screen pass, which no longer exists |
| A water rule of its own | Removed when this was merged. The transmission atlas has the rule for both kinds of shadow, see `render-features.md` |

## Optimizations

| Change | Why it is cheaper | Quality |
|---|---|---|
| No shadow lookup where the light adds less than half a step of an 8 bit colour | Skips the ray, or the reads from the maps, at the rim of every light. With 81 lights, ray traced frames went from 8.1 to 6.1 ms and shadow map frames from 3.9 to 3.3 ms. One noisy run each, so only the direction is certain | Below what the picture can store. No visible change in the pictures compared |
| Compaction | 60 to 75 % less memory for structures | None |
| 20 bytes of shading data per quad, 24 in the prototype | Normals are not needed any more | None |
| Only sections near lights, only after real block changes | Memory and builds follow lit places | None |
| Rays ignore faces turned away from the light | One hit per closed block instead of two. Not measured on its own | Same rule as the shadow maps |
| No shadow maps for ray traced lights | Their memory is freed | None |
| At most 8 meshes waiting and 8 builds per frame | Bounds the work of a frame | New lights use a shadow map for some frames |

## Tests

Before the merge, on the branch:

| Run in `qa/runs/` (not in Git) | Setup | Result |
|---|---|---|
| `fin-vk` | Vulkan | Passed, with improved transparency |
| `rt-valid` | Same, with Khronos validation and synchronisation checks, without improved transparency | Passed, no messages |
| `fin-terrain` | Generated land and sea, three places | Passed |
| `fin-all` | The scenario `all` of the port, ray tracing off | Passed |
| `fin-opengl` | OpenGL 4.6 with the setting on | Passed, one log line with the reason |
| `fin-gl33` | Software OpenGL 3.3 with the setting on | Passed, one log line with the reason |
| `rt-missing` | Vulkan, with an extension that does not exist. Ran before faint light was skipped | Passed, one log line with the reason |
| `rt-bench`, `rt-bench-before`, `rt-bench-after` | Frame times | See RT-DESIGN |

After the merge, with 61 unit tests passing (9 of them in `rt/`):

| Run in `qa/runs/` (not in Git) | Setup | Result |
|---|---|---|
| `mr-restart` | Vulkan, off at start, then turned on (`rt-restart`) | Passed. No ray tracing extension on the device, the choice is saved, shadow maps stay, one log line, restart text in the tooltip |
| `mr-rt` | Vulkan, on from the start (`rt`) | Passed, with a forced failure, recovery and improved transparency |
| `mr-valid` | Same, with Khronos validation and synchronisation checks, without improved transparency | Passed, no messages |
| `mr-surfaces-rt` | Lit water, glass and slime with ray tracing (`surfaces`) | Passed, looks like the shadow map pictures |
| `mr-off-vk`, `mr-off-rt` | `master-off`, ray tracing off and on at start | Passed, pixel-identical with the mod off |
| `mr-all-vk` | `all` on Vulkan, ray tracing off | Passed |
| `mr-all-gl` | `all` on OpenGL 4.6, setting on | Passed with shadow maps, one log line with the reason |
| `mr-gl-33` | `all` on software OpenGL 3.3 without the newer extensions, setting on | Passed with shadow maps, one log line with the reason |
| `mr-missing` | Vulkan, with an extension that does not exist (`rt-unavailable`) | Passed with shadow maps, the reason is logged |

Mean difference between ray tracing and shadow maps, over the whole picture and at four times the normal strength, from `mr-valid`: shapes 0.40 %, glass 0.30 %, water 0.32 %, lit surfaces 0.26 %, tinted entity shadows 0.24 %. The lake shows 0.59 %, nearly all of it the animated water texture. The average colour of three parts of its bed differs by at most 2 of 255, so water weakens light equally with both.

Pictures of both providers were compared by eye in each scene.

Not tested after the merge: frame times, and the scenarios `rt-terrain`, `travel` and `settings`.

Not tested: any other graphics card or driver, Windows, macOS, a running 26.4.1, multiplayer, long sessions, resource packs, other mods than Sodium while ray tracing is on, and the limit of 1024 sections in the game (it has unit tests).

## Known risks

| Where | Risk |
|---|---|
| Any | Slower than shadow maps in the scenes measured, and clearly so with many overlapping lights |
| Any | Tested on one card only. Expectations for others are in RT-DESIGN, "Platform risks" |
| Any | A driver that fails with the features enabled can keep the game from starting once the setting is on. RT-DESIGN, "Platform risks", says how to turn it off from outside |
| Any | A crash or hang inside the graphics driver cannot be caught |
| Any | The fallback after a failure was tested with one kind of exception, on the mesher's thread pool |
| Game updates | `SectionMesh` reads the terrain vertex format. The four mixins are required, so the game stops at start if one of their targets is gone. They have not been checked against 26.4.1 |
| Turning it off | The maps of all visible lights are drawn in one frame, which can be felt with many lights |
| Same place, other look | Stacked glass lets through a different amount of light than with shadow maps |

## Open decisions

| # | Question |
|---|---|
| 1 | Stacked glass: every layer counts with ray tracing, only the nearest with maps |
| 2 | Limit the number or distance of ray traced lights below that of shadow maps, to bound the cost in dense scenes |
| 3 | Limit of 1024 sections as a setting |
