# Port to Minecraft 26.4 and to one renderer for OpenGL and Vulkan

This record covers the port of the `v6` branch from Minecraft 26.1.2 and Sodium 0.9.2 to Minecraft 26.4 and Sodium 0.9.4, and the rewrite of its rendering so that the same code runs on both graphics backends of the game. It also covers the parts of 4.3.8 that v6 had not finished, mainly sky light. The result is the shadow map renderer, which is complete without hardware ray tracing and is the fallback for it.

- Upstream base: `b71936c5` (branch `v6`, tag `upstream-v6-base-2026-12-21`)
- 4.3.8 release: `b8ea42a3` (tag `upstream-4.3.8-release`), called "release" below
- 4.3.8 tip: `2429b5dc` (tag `upstream-4.3.8-reference`), called "tip" below
- Fork commits: from `d4e28736`
- "Fault *n*" refers to the list in `docs/ADOPTION-PLAN.md`

Kotlin and Java paths are relative to `src/main/kotlin/` and `src/main/java/`. "New package" is `com/thenathe/vibrancyvulkanized/`, "upstream package" is `net/typho/vibrancy/`.

Written before 0.3.0, when the mod was in Kotlin. The class of a `.kt` file named here is in `src/main/java` now, in the same package. See [java-rewrite.md](java-rewrite.md).

## How a frame works now

| When | Fabric event | What happens |
|---|---|---|
| Extraction | `LevelRenderEvents.END_EXTRACTION` | Models of entities and block entities near lights are collected |
| Before the main pass | `BEFORE_RENDER_PASS` | Entity geometry is uploaded, lights are sorted and culled, shadow maps are redrawn if needed |
| After opaque terrain | `AFTER_OPAQUE_TERRAIN` | Block light, subtle light and sky light are added to the terrain, inside the game's own render pass |
| After entities | `AFTER_SOLID_FEATURES` | Block light is added to entities |
| End | `AFTER_RENDER_PASS` | Clean-up |

All of it uses Fabric events. The mod does not hook `LevelRenderer.lambda$addMainPass$0`, which the ray tracing prototype does, so the two do not meet there.

## Decisions

| Decision | Reason |
|---|---|
| Plain Loom build for one target, in place of Stonecutter with Fabric and NeoForge scripts | Only Fabric 26.4 is a target. The multi-version setup had one version left and no working NeoForge build to preserve |
| Mod id `vibrancy_vulkanized`, provides `vibrancy` | Other mods and packs that ask for `vibrancy` still find it, and the two cannot be installed together by accident |
| Asset namespace `vibrancy` and the `rtx/` folders stay | Resource packs made for v6 keep working |
| Normals come from screen-space derivatives | v6 added 4 bytes to every terrain vertex through five mixins into Sodium's meshing. See Optimizations |
| Shadows come from a provider | See the next section |
| Lights are added inside the game's main render pass | No copy of colour or depth is needed, and no extra pass on tile-based GPUs |

## The shadow provider interface

`render/LightShadowProvider.kt` decides which points a block light reaches past terrain. Falloff, colour, specular, flicker, fog, blending and entity shadows are the same for every provider.

A provider supplies:

1. a shader define, and a `terrainShadow(lightToFrag, normal, radius, flags)` function in GLSL that `include/shadow_term.glsl` includes under that define;
2. a bind group layout with whatever that function reads;
3. `unavailableReason()`, which returns null if the device can run it. If it returns a reason, `BlockLightRenderer.shadows` logs it once and keeps the provider it had;
4. optionally one `uvec4` of push constants, for example for buffer addresses.

| Push constants (128 bytes are guaranteed) | Used |
|---|---|
| Block light | 48 bytes, 64 with the optional `uvec4` |
| Sky light | 112 bytes |
| Subtle light | 32 bytes |

`render/EntityShadowMaps.kt` does not depend on the provider, so a ray tracing provider for terrain keeps entity shadows from maps. `render/SkyShadowProvider.kt` is the same idea for sky light. Its 112 bytes leave one `vec4`. A provider that needs more should use a uniform buffer.

## API mapping

### Game

| Upstream (26.1.2) | Now (26.4) |
|---|---|
| `com.mojang.blaze3d.systems.RenderPass` | `com.mojang.renderpearl.api.commands.RenderPass` |
| `com.mojang.blaze3d.textures.*` | `com.mojang.renderpearl.api.textures.*` |
| Cast to `GlRenderPass`, `GlCommandEncoder.trySetup`, reading the last `GlProgram` | `RenderSystem.getCompiledPipelineNullable(pipeline, pass.activeSubpass())`, then `pass.setPipeline` |
| `glGetUniformLocation` and `glUniform*` for every light | `withPushConstantSize` on the pipeline and `pass.pushConstants` |
| `glBindSampler`, `glActiveTexture`, `glBindTexture` | `BindGroupLayout` on the pipeline and `pass.setUniform(name, view, sampler)` |
| `glBindAttribLocation` in a mixin into `GlProgram` | `withVertexBinding(0, format)`; attributes are matched by name |
| `nglMultiDrawElementsBaseVertex` | `pass.multiDrawIndexed` or `drawIndexedIndirect`, chosen by `render/DrawMode.kt` |
| `GlVertexArray` of Sodium's tessellation | `pass.setVertexBuffer(0, buffer.slice())` |
| Shadow map drawn with raw viewport and clear calls | `RenderPassDescriptor` with clear values, `pass.setViewport` and `pass.enableScissor` |
| OpenGL depth range in shaders | `RENDERPEARL_DEPTH_IS_ZERO_TO_ONE`, handled in `include/clip_space.glsl` |
| Depth 0 near, 1 far | Reversed: 1 near, 0 far, cleared to 0, `GREATER_THAN_OR_EQUAL` |
| Debug entries keyed by `Identifier` | `ResourceKey` in `BuiltInClientRegistries.DEBUG_SCREEN_ENTRY` |
| `RenderPipelines` shader constant in `<clinit>` | Moved to `lambda$entity$0` |

### Sodium

| Upstream (0.9.2) | Now (0.9.4) |
|---|---|
| `client.gl.device.MultiDrawBatch` | `client.gpu.device.batch.MultiDrawBatch` |
| `client.gl.arena.*` | `client.gpu.arena.*` |
| `client.gl.tessellation.GlIndexType` | `renderpearl.api.pipeline.IndexType` |
| Chunk shader interface with GL uniforms | Sodium's own `u_Globals` uniform buffer, bound by name |
| Per-region GL tessellation | `region.resources.geometryBuffer` |
| Not used | `region.getCachedBatch(pass)` with `DrawContext`, for sky light |

Sodium's code is called and mixed into. None of it is copied. Its shader files `globals`, `fog`, `chunk_vertex` and `chunk_material` are used through `#include`.

### Push constants and pipeline changes

Uniforms set by name survive `setPipeline`. Push constants do not, and have to be pushed again. `PushConstants.push` says so.

## Upstream files changed

### Build and metadata

| File | Change |
|---|---|
| `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, Gradle wrapper | Single target, Loom 1.19.7, Java 25, Gradle 9.8.0. Unit tests and the QA driver have source sets of their own. The publishing setup, which pointed at upstream's Modrinth project, is gone |
| `build.fabric.gradle.kts`, `build.neoforge.gradle.kts`, `stonecutter.gradle.kts`, `versions/` | Removed |
| `src/main/templates/*` | Moved to `src/main/resources/`. New identity, upstream's issue tracker link removed |
| `vibrancy.accesswidener` | Entries for 26.4 |
| `LICENSE` | Second copyright line. Upstream's stays |
| `.gitignore` | QA runs |

### Java

| File | Change |
|---|---|
| `ext/RenderRegionExt.java`, `mixin/storage/RenderRegionMixin.java` | The region now holds its light storage and a geometry version. The version changes whenever Sodium moves or replaces geometry, and draw lists are only used while it stays the same (suspected fault S1). The dormant sky light batches are gone (faults 21 to 23) |
| `mixin/atlas/AtlasManagerMixin.java` | No longer blocks a worker thread while waiting for the block atlas (S6). Overlay sprites are kept out of the game's global sprite lookup |
| `mixin/collection/BlockMixin.java` | Tests the neighbour, like the Sodium counterpart (S10) |
| `mixin/collection/DefaultChunkRendererAccessor.java`, `mixin/render/RenderSectionManagerAccessor.java` | More accessors for Sodium's draw context, index buffer and chunk renderer |
| `mixin/debug/DebugScreenOverlayMixin.java` | New key type |
| `mixin/render/LightmapRenderStateExtractorMixin.java` | The End flash is only taken out of the lightmap while sky light draws one (fault 15) |
| `mixin/render/RenderPipelinesMixin.java` | New target method |
| `mixin/render/SpriteContentsMixin.java` | Compares whole frames, each at its own place in the image, on the sprite Sodium reports (faults 7 and 8). Computed on first use |

Removed, because they only existed for OpenGL calls or for the additional vertex normal:

- `ext/ChunkVertexExt.java`
- `mixin/normal/`: `BlockRendererMixin`, `ChunkVertexConsumerMixin`, `ChunkVertexMixin`, `CompactChunkVertexMixin`, `DefaultFluidRendererMixin`
- `mixin/init/GlProgramMixin.java`
- `mixin/render/`: `GlCommandEncoderAccessor`, `GlCommandEncoderMixin`, `GlRenderPassAccessor`, `GlVertexArrayTessellationAccessor`, `GpuDeviceAccessor`, `RenderPassAccessor`, `TextureManagerAccessor`
- `mixin/collection/`: `ChunkBuildBuffersAccessor`, `RenderSetupAccessor`, `RenderTypeAccessor`
- `storage/MultiBufferSourceButBetter.java`

### Kotlin (upstream package)

| File | Change |
|---|---|
| `Vibrancy.kt` | Hooks Fabric's level render events. Pipelines moved to `LightPipelines`. A changed section only notifies regions next to it. GPU memory is freed when the client stops |
| `BlockLightInfoLoader.kt` | A child file overrides its parent instead of the other way round (9), mixed value types no longer crash (10), order of files does not matter (11), a broken file is logged and skipped (12). The merging itself is in `util/JsonInheritance.kt` |
| `BlockLightType.kt` | Registries are replaced as a whole on reload, since meshing threads read them. New optional `flicker` field |
| `SkyLight.kt` | Rewritten, see Adopted |
| `storage/RaytracedLight.kt` | Holds one light and draws it. Shadow maps moved to the provider. Sections are found with `shr 4` (fault 1) |
| `storage/BlockLightStorage.kt` | Only the lights of one region. Budgets and drawing moved to `BlockLightRenderer`. Lights of unloaded sections are removed at once (S12). The palette can report blocks that are gone, so sections are searched before a light is added |
| `storage/SubtleLightSection.kt` | Light data goes to the shared atlas, in four channels (S11). Empty sections are removed and neighbours are created (fault 14) |
| `util/ShadowMap.kt` | Colour is optional. Maps are pooled |
| `util/StateFunction.kt` | Type bound required by the new codec signature |
| `debug/VibrancyDebugInfo.kt`, `debug/ShadowMapTooltipComponent.kt` | New API and counters. Looking at the screen no longer allocates the sky map (fault 16) |
| `GlExtensions.kt`, `storage/NoOpVertexConsumer.kt`, `storage/EntityShadowBuffer.kt` | Removed. `render/EntityGeometry.kt` replaces the last one (faults 19 and 20, S2 to S5) |

### Shaders (`src/main/resources/assets/vibrancy/shaders/`)

| File | Change |
|---|---|
| `raytraced_light/shadow_map.{vsh,fsh}` | One face at a time with real perspective, so the GPU clips triangles (fault 17). Same file for terrain and entities, with the light's real radius and offset (fault 2) |
| `raytraced_light/render.{vsh,fsh}` | Same file for terrain and entities. Fog (fault 18). Stops early outside the radius |
| `raytraced_light/render_dynamic.vsh`, `shadow_map_dynamic.vsh`, `sky_light/shadow_map.fsh` | Removed, covered by the shared ones |
| `subtle_light/render.{vsh,fsh}` | Reads the atlas. Fog |
| `sky_light/*` | Rewritten |
| `include/shadow_map.glsl` | Filtering stays inside a face (S9) |
| `include/pixel_alignment.glsl` | No division by zero for faces seen edge-on (S8) |

### Assets

`assets/minecraft/rtx/block_light/torch.json` and `wall_torch.json` have `"flicker": 0.05`.

### Faults 3 to 6 and 13

| Fault | State |
|---|---|
| 3, 4: entity shadows that stay or freeze | Fixed. A light without entities, or out of range, has no entity map |
| 5: tint that stays after the last glass is removed | Fixed. The map is returned to the pool |
| 6: light drawn before its shadow map | Fixed. `isReady` has to be true first |
| 13: `assets/create/` and `resource_packs/glowing_ores/` in the old format | Not touched, see Open decisions |

S7 (an image possibly closed twice) was not looked into further. Nothing showed up on resource reload.

## Files added

| File in the new package | Purpose |
|---|---|
| `VibrancySettings.kt` | Every setting, in one place |
| `render/BlockLightRenderer.kt` | Sorts, limits and draws lights of all regions. Holds the current provider |
| `render/LightShadowProvider.kt`, `render/ShadowMapProvider.kt` | The interface and its shadow map version |
| `render/SkyShadowProvider.kt`, `render/SkyShadowMapProvider.kt` | The same for sky light |
| `render/EntityGeometry.kt`, `render/EntityShadowMaps.kt` | Entity models, built once per frame, and their shadows |
| `render/SubtleLightAtlas.kt` | Texture pages for subtle light |
| `render/LightPipelines.kt` | All pipelines |
| `render/DrawMode.kt`, `render/DrawList.kt` | Terrain draws in whichever form the device supports |
| `render/CubeShadowProjection.kt`, `render/ScissorRect.kt`, `render/PushConstants.kt`, `render/LightFrame.kt` | Helpers |

In the upstream package: `SkyLightInfoLoader.kt`, `storage/SubtleLightStorage.kt`, `util/JsonInheritance.kt`.

New shader includes: `block_light`, `clip_space`, `light_fog`, `shadow_term`, `shadow_map_term`, `sky_light`, `sky_shadow_term`, `terrain_vertex`.

Tests are in `src/test/`. The client driver is in `src/clientqa/`, started with `qa/go.sh`; it is not part of the mod's jar.

## Adopted from 4.3.8

| What | How | Upstream source |
|---|---|---|
| Sky light: colour by time of day, moon phase and weather, End flash | Adapted | release: `sky/impl/OverworldSkyLightType.kt`, `OverworldSkyLightInfo.kt`, `OverworldSkyLightStorage.kt`, `shaders/sky/overworld/` |
| Sky light settings per dimension | Rewritten from the idea | release: `sky/SkyLightInfoLoader.kt`, `SkyLightRegistry.kt` |
| Limit of 400 lights, nearest first | Rewritten from the idea | release: `block/impl/RayPointLightType.kt` |
| Entity shadows limited by distance and number of lights | Rewritten from the idea | release: `block/impl/RayPointLightType.kt` |
| Flicker | Adapted. Computed once per light instead of per pixel | tip: `shaders/include/fragment.glsl`, value from `rtx/block_lights/by_block/torch.json` |
| Fog on added light | Rewritten from the idea, with Sodium's fog functions | release: `shaders/include/fragment.glsl` |

Not taken over from sky light: the per-chunk meshes (Sodium's regions are drawn instead) and the 15 degree tilt of the sun, which would not line up with the sun in the sky.

## Optimizations

The state in v6 is the comparison, unless noted. "Quality" is the effect on the picture.

| Change | Why it is cheaper | Quality |
|---|---|---|
| Terrain in the sky shadow map is drawn again only when the camera has moved to another 2 block step, the sun has moved 0.1 degrees, or terrain changed, and for the last at most once per tick. Entities are in a map of their own | All loaded terrain is drawn into this map, which most frames now skip. Measured, see below | Steps of 0.1 degrees are smaller than a map pixel for shadows up to about 30 blocks long |
| Sky light uses the draw batches Sodium already made for the frame | No second visibility test or list | None |
| Solid shadow maps have no colour texture | Half the memory per map. Nothing read the colour | None |
| Shadow maps are pooled, and only exist for lights that were drawn | Memory follows the lights in view instead of the lights loaded | None |
| A section is only drawn into the cube faces it touches | v6 drew everything six times and discarded pixels | None |
| Each light is limited to its rectangle on screen | Pixels outside its reach are never shaded | None |
| Lights are sorted by distance, limited to 400 and tested against the view | Cost follows what is on screen | Lights past the limit are missing. There is no fade |
| One update budget for all regions, nearest first (8 maps for changes and 8 for animations per frame) | v6 allowed one per region, so many regions could update in one frame | New lights far away can appear some frames later |
| Animated tint redraws only the tint map, once per tick, within 32 blocks | v6 was meant to redraw both maps every frame, which a bug kept from happening | Animation of the tint stops beyond 32 blocks |
| Entity models are built once per frame for all lights, and only those that a light reaches | v6 built them again for each light, with a linear search per entity | None |
| No additional normal in terrain vertices | 20 bytes instead of 24 for all terrain, lit or not. Five fragile mixins are gone | None on flat faces. Not compared with v6 side by side |
| Subtle light uses one atlas page for up to 162 sections | No texture change per section | None |
| A changed section only notifies neighbouring regions | v6 went through every light of every region | None |

Not done: smaller overlay atlases, lower map resolution for distant lights, 16 bit depth, skipping entity maps whose entities did not move. The later performance pass is in [performance-sweep.md](performance-sweep.md).

### Measured

Flat world, 81 torches each with a block beside it, daytime, 854x480, render distance 8, Radeon RX 9070 XT, Ryzen 7 5800X3D. Average frame time over 5 seconds, three rounds in one session, each round going through all the rows (`qa/run_client.py <label> bench`). The numbers are the mean of the three rounds.

| | Vulkan | OpenGL |
|---|---|---|
| Mod off | 0.75 ms | 0.25 ms |
| Everything on | 1.18 ms | 0.39 ms |
| Everything on, sky shadow map drawn every frame | 1.67 ms | 0.55 ms |

- Keeping the sky shadow map saves about 0.5 ms and 0.15 ms per frame here. A flat world is an easy case for that map.
- Rounds of the same row differ by up to 0.24 ms on Vulkan and 0.12 ms on OpenGL. Turning only sky light off was within that, so its remaining cost is not known.
- The two columns cannot be compared with each other. Vulkan ran on Xvfb, where each frame is copied by the CPU; OpenGL ran in a headless gamescope.
- No other optimization was measured on its own, and neither v6 nor 4.3.8 was run for comparison.

## Tests

All client runs used Minecraft 26.4, Sodium 0.9.4, Fabric API 0.169.2 and this mod. The scenario `all` builds a scene for each feature, checks counters such as leftover lights, and takes a normal picture, one with block light at four times the strength, and one with the mod off. Runs are in `qa/runs/<name>/` (not in Git).

| Run | Device | Draw form | Result |
|---|---|---|---|
| `vk-final`, `vk-debug` | Vulkan, RX 9070 XT (RADV) | Interleaved | 14 checks passed |
| `vk-valid` | Same, with Khronos validation and synchronisation checks | Interleaved | Passed. The only message was about objects left at exit, fixed since |
| `vk-indirect` | Same, with validation | Indirect | Passed, no messages |
| `vk-single` | Vulkan, RX 9070 XT | Single | Passed |
| `gl-gpu` | OpenGL 4.6, RX 9070 XT (radeonsi) | Separate | 14 checks passed |
| `gl-final` | OpenGL 4.6, software (llvmpipe) | Separate | 14 checks passed |
| `gl-33` | OpenGL 3.3, software, without clip control, indirect draws, storage buffers and direct state access | Separate | 14 checks passed, with the -1 to 1 depth range |
| `vk-companions` | Vulkan, RX 9070 XT, with Lithium 0.27.1, FerriteCore 9.0.0, ScalableLux 0.3.0-alpha.0.10 and Fabric Language Kotlin 1.14.4 | Interleaved | 14 checks passed |
| `vk-travel` | Vulkan, RX 9070 XT, generated terrain in six places | Interleaved | Passed, no lights left behind |

Pictures of the four final configurations differ from `vk-final` by at most 1.7 % on average. The largest differences are rain and the End flash, which are never the same twice.

ScalableLux 0.3.0-alpha.0.11 only supports 26.4.1, so the last version for 26.4 was used.

There are 13 unit tests for the cube projection, screen rectangles, file inheritance and the subtle light neighbours.

Not tested: a running 26.4.1 client (the code compiles against 26.4.1 with Fabric API 0.170.0), Windows, macOS, Intel, Nvidia, multiplayer, long sessions, resource packs, high light counts near the limit of 400, other mods than the ones above.

## Removed or deferred

This is the state after the port. The rendering features in this table have since been added, see [rendering features](render-features.md), and so have the settings and block data, see [settings and resources](settings-and-resources.md).

| What | State |
|---|---|
| Light on translucent surfaces such as water and glass | Not in v6 either. 4.3.8 has it |
| Shadows of translucent entity models | Deferred. They cast none |
| Sky light on entities | Deferred. They keep the game's own light and do cast shadows |
| Flicker of subtle lights | Deferred |
| Material textures (specular) on entities | Deferred |
| Fade at the light limit | Deferred |
| Turning off the game's round entity shadows while entity shadows are on | Deferred. Both are drawn. 4.3.8 does it in `mixin/EntityRenderDispatcherMixin.java` |
| Boxes around lights in the debug screen | Removed. The text, the shadow map preview and the reload key stay |
| Config file and screen | Waits for a decision. `VibrancySettings` is read every frame, so a screen only has to set its fields |
| Sable, Flywheel, Create, inventory lights | Wait for a decision |
| Block data that 4.3.8 has and v6 lacks | Not added |
| NeoForge | Removed with the build scripts |

## Known risks

| Where | Risk |
|---|---|
| Any | Only tested on one machine: Linux, AMD Radeon RX 9070 XT, Mesa, plus Mesa's software OpenGL |
| Any | Mixins and accessors into Sodium internals. An update of Sodium can break them, and `fabric.mod.json` has no upper limit for its version |
| Any | Armour and similar layers are drawn by the game with a small offset that the light pass does not copy. The depth bias is expected to cover it. Light could flicker on such layers |
| Any | Other mods that replace Sodium's vertex format or terrain passes, such as shader loaders, were not tested and are not declared incompatible |
| Windows | Not tested. AMD's and Intel's OpenGL drivers there are the least like Mesa. If a driver rejects a pipeline, that light type is switched off with one log line |
| macOS | Not tested. Through MoltenVK the number of draws per call and the indirect draws may be missing. `DrawMode` falls back to single draws. Depth bias can behave differently there, visible as light that flickers on terrain |
| Intel, integrated GPUs | The 4096 pixel sky map is 64 MiB, and the half size tint and entity maps 48 MiB more. `skyLightResolution` lowers it. It is also limited to the size the device reports |
| Nvidia | Not tested. Sodium prefers other draw forms there on OpenGL. All four forms were tested on AMD or software drivers only |

Which path is used depends only on `DeviceFeatures` and `DeviceLimits`. Vendor names and the operating system are never looked at. Shaders need nothing past OpenGL 3.3 apart from what the game itself translates, and no storage buffers.

## Open decisions

All of these have since been settled: 1 and 2 in [rendering features](render-features.md), 3 to 6 in [settings and resources](settings-and-resources.md).

| # | Question |
|---|---|
| 1 | **Strength of water as tinted glass.** The tint map treats water like any translucent block, as v6 does. Lake beds get darker under block light and sky light. The ray tracing prototype does the same. Left as it is so that both change together |
| 2 | **Sky light at noon.** It is added on top of the game's own light, as in 4.3.8, with the same brightness of 0.6. Light blocks such as sand get close to white |
| 3 | **Global change to the look from v6.** `RenderPipelinesMixin` turns off directional light in the entity pipelines that light each face. It applies even when the mod is switched off in `VibrancySettings`. The other one, hiding the End flash from the lightmap, now only applies while sky light draws a flash of its own |
| 4 | **Old format resources.** `assets/create/` and `resource_packs/glowing_ores/` are never loaded. Convert, read the old format, or delete |
| 5 | **Missing overlay sprites.** Some of upstream's transmission and material textures belong to blocks that have since been renamed. The log has an error line for each. Rename or remove |
| 6 | **Config screen.** Own screen or a library |
