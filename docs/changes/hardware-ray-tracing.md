# Hardware ray traced shadows for block lights

This record covers an optional second way to work out the terrain shadows of block lights, with the ray tracing units of the graphics card. It is off by default, and only asks the graphics driver for anything if it is on when the game starts. Shadow maps, described in [port-26.4.md](port-26.4.md), stay the default and the fallback. How it works, measurements and platform notes are in [RT-DESIGN.md](../RT-DESIGN.md).

- Upstream base: `b71936c5` (branch `v6`, tag `upstream-v6-base-2026-12-21`)
- Fork commits: `4cf939fd`..`b190eb0b` on top of `411cad9b`, the merge with settings and rendering features, and `d28e0b8b`..`abc87e88` for the limits and the lower cost
- State: works on the one machine it was tested on (Linux, AMD RX 9070 XT, RADV). Somewhat slower than shadow maps there, see RT-DESIGN, "Measured"

Upstream has no hardware ray tracing. Its "raytraced lights" use shadow maps in v6.

"New package" is `com/thenathe/vibrancyvulkanized/`, "upstream package" is `net/typho/vibrancy/`. Both are under `src/main/java/`. This was written in Kotlin and rewritten in Java for 0.3.0, see [java-rewrite.md](java-rewrite.md).

## Added

| File | Purpose |
|---|---|
| `rt/RayTracing.java` | Follows the setting, starts and stops, falls back after a failure. What a settings screen calls |
| `rt/RayQueryProvider.java` | The `LightShadowProvider` |
| `rt/TracedTerrain.java` | Which sections exist, when they are made again, which lights are ready |
| `rt/SectionSelection.java` | Sections a light reaches, and the limit. No game state, unit tested |
| `rt/LightRecord.java` | Layout of a light in graphics memory |
| `rt/RayTracingSupport.java` | Detection, and the reason if it is not available |
| `rt/RayBudget.java` | Which of the nearest lights are ray traced, and the fade between rays and shadow map. No game state, unit tested |
| `rt/SectionMesher.java`, `rt/SectionMesh.java` | Terrain as quads, made on a background thread |
| `rt/OpaqueQuads.java` | Joins the faces of solid blocks into larger rectangles. Unit tested |
| `rt/AccelerationStructures.java` | Builds, compaction, release |
| `rt/DeviceMemory.java` | Vulkan memory with buffer addresses |
| `rt/mixin/` | See the list below |
| `vibrancy_rt.mixins.json` | Mixins of this part, apart from the others |
| `shaders/include/ray_query_term.glsl` | `terrainShadow` with a look at the shadow map and a ray query |
| `shaders/raytraced_light/render_ray_query.fsh` | Fragment shader with the GLSL version and extensions that ray queries need |
| `config/HardwareRayTracing.java` | What the config screen says: not available, needs a restart, or stopped working |
| `src/test/java/.../rt/` | 19 unit tests: section selection, packing, limits and fading, joined faces |
| `src/clientqa/java/.../qa/RayTracingQa.java` | Scenarios `rt`, `rt-terrain`, `rt-bench`, `rt-budget`, `rt-plants`, `rt-unavailable`, `rt-restart` |
| `src/clientqa/java/.../qa/GpuTimer.java` | Time the graphics card spends on the main render pass and on what is prepared before it, for `rt-bench` and `ambient-traced-bench` |

Settings:

| Id | `VibrancySettings` | Default | Range | What it trades |
|---|---|---|---|---|
| `rayTracing.enabled` | `hardwareRayTracing` | off | | |
| `rayTracing.maxLights` | `maxRayTracedLights` | 32, 8 on slow devices | 8 to 400 | Lights beyond the nearest ones use shadow maps, with softer and less exact edges |
| `rayTracing.distance` | `rayTracedLightDistance` | 48 blocks, 24 on slow devices | 8 to 256 | The same for lights farther away. From about 50 blocks a texel of the maps is close to the size of a pixel |
| `rayTracing.onlyShadowEdges` | `raysOnlyAtShadowEdges` | on | | On: rays only where the light's shadow map leaves doubt. Off: a ray for every pixel, and no shadow maps for ray traced lights |

The last three apply at once. A light that changes between rays and shadow map is drawn with both for half a second, with weights that add up to one, and never changes to something that is not ready. Lights behind the camera count too, so turning around changes nothing.

`rayTracing.enabled` in detail:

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
| `render/BlockLightRenderer.java` (new package) | Always keeps the shadow maps, and chooses the provider for each light. The setter for replacing the provider is gone, `RayTracing` decides |
| `render/LightShadowProvider.java` | `hasEntityShadows`, so that a later provider can take over entity shadows |
| `render/ShadowMapProvider.java` | `catchUp` draws the maps of all visible lights at once after ray tracing went away. `retain` frees maps that are not needed |
| `storage/RaytracedLight.java`, `storage/BlockLightStorage.java` (upstream package) | Take the provider of the light. A changed block invalidates both providers |
| `debug/VibrancyDebugInfo.java` | One line about ray tracing |
| `Vibrancy.java` | Calls `RayTracing.init()` |
| `shaders/raytraced_light/render.fsh` | Its code moved to `shaders/include/block_light_surface.glsl`, which the ray query version includes as well. No shadow lookup for light too faint to see, **which affects shadow maps too**. Still version 330 |
| `render/LightPipelines.java` | Takes the fragment shader from the provider |
| `config/Setting.java` | A switch can add a notice to its tooltip |
| `config/screen/SettingsList.java` | A switch that cannot be used says "Unavailable", and the tooltip says that the player's choice is kept |
| `storage/RaytracedLight.java`, `render/BlockLightRenderer.java` | A light can be drawn with two providers, each with a share of its brightness, while it fades from one to the other |
| `render/ShadowMapProvider.java`, `rt/RayQueryProvider.java` | Rays use the light's depth maps as well. If a map is out of date, that light gets a ray for every pixel until it is drawn again |
| `shaders/include/block_light_surface.glsl`, `shadow_term.glsl`, `shadow_map_term.glsl` | `terrainShadow` is told how much the light adds to the pixel. Shadow maps ignore it, so their picture is the same |
| `rt/SectionMesh.java` | **Fault fixed**: grass and flowers stood up to 1/30 block beside the place where Sodium draws them, because the game's terrain format rounds their random offset, and shaded themselves. The exact offset is used now |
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
| Rays only at shadow edges | The shadow map is compared with the plane of the surface in 4x4 texels around the pixel. If none or all of them are covered, that is the answer. Otherwise, or with coloured glass in the way, a ray decides | See RT-DESIGN, "How much the picture changes" |
| Shorter rays | At an edge the ray ends just behind the closest thing the map has in that direction | None found |
| No rays for light under 3 of 255 | The shadow map alone decides there | An edge can be one map texel off, in light too weak to notice |
| Solid faces joined into rectangles, no shading data for them | A flat floor of a section is one quad instead of 256. 80 to 90 % less memory for structures | None. Other faces are left as they were |
| No shadow maps for ray traced lights | Their memory is freed. Only with "Rays Only at Shadow Edges" off | None |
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

After the limits and the lower cost, with 71 unit tests passing (19 of them in `rt/`):

| Run in `qa/runs/` (not in Git) | Setup | Result |
|---|---|---|
| `fz-rt` | Vulkan, on from the start (`rt`, with the new limits and plants) | Passed. The limits are kept, lights fade from one side to the other and none goes dark |
| `fz-valid` | Same, with Khronos validation and synchronisation checks, without improved transparency | Passed, no messages |
| `q5-terrain` | Generated land and sea (`rt-terrain`) | Passed |
| `fz-off`, `fz-off-plain` | `master-off`, ray tracing on and off at start | Passed, pixel-identical with the mod off |
| `fz-all`, `fz-all-rt` | `all` on Vulkan, ray tracing off and on | Passed |
| `fz-all-gl` | `all` on OpenGL 4.6, setting on | Passed with shadow maps, one log line with the reason |
| `fz-settings-gl2` | `settings` on OpenGL 4.6, setting on | Passed. The page says "Unavailable", the tooltip says why and that the choice is kept |
| `fz-restart`, `fz-surfaces` | `rt-restart`, `surfaces` | Passed |
| `bench-before-a` to `-d`, `bench-after-a` to `-d`, `bench-before-long` | Frame times | See RT-DESIGN, "Measured" |

Not tested after the merge: the scenario `travel`. Not tested with the new limits: many block changes near lights, and the simulated missing extension.


Not tested: any other graphics card or driver, Windows, macOS, a running 26.4.1, multiplayer, long sessions, resource packs, other mods than Sodium while ray tracing is on, and the limit of 1024 sections in the game (it has unit tests).

## Known risks

| Where | Risk |
|---|---|
| Any | Still slower than shadow maps in the scenes measured |
| Rays only at shadow edges | A shadow map only has the sections Sodium has built, which are those the camera has seen. Something never seen that shades a visible place is missing from the map. Where no shadow edge is near, the pixel is then lit until that section is seen, as with shadow maps. Off, rays do not depend on it |
| Rays only at shadow edges | Something thinner than a texel of the map can be missed. The 4x4 texels make this rare. In a field of grass 0.1 % of the pixels differed at four times the normal light |
| Rays only at shadow edges | Ray traced lights keep their shadow maps, about 0.5 MB each and twice that with coloured glass or water near it. That is as much as without ray tracing, but comes on top of the structures |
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
| 2 | Limit of 1024 sections as a setting |
