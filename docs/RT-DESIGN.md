# Hardware ray traced shadows: design notes

These notes describe the prototype in `rt-spike/`, a standalone Fabric mod for Minecraft 26.4 (`vibrancy_rt`). It is not wired into the real mod yet.

**Verdict:** feasible. Block lights cast per-pixel ray query shadows inside the running game, on its own Vulkan device, with vanilla rendering and with Sodium 0.9.4. No raw Vulkan pipeline or descriptor set is needed.

It has run on one machine only: AMD RX 9070 XT, RADV (Mesa 26.3.2), Linux. Anything said below about other hardware is an expectation.

## How it works

1. **Opt-in.** `VulkanFeatureSets.optionalFeatureSets()` gets one more set holding the acceleration structure, ray query and buffer address extensions and features. The game enables an optional set only when the device has all of it, so an unsupported device starts as usual. `RayTracingSupport.isAvailable()` and `unavailableReason()` are the only gate. There are no vendor or OS checks.
2. **Lights.** `BlockLights` finds light-emitting blocks from chunk loads and block changes and keeps the nearest 32 within 64 blocks. Their colours are stand-ins for the real mod's light data.
3. **Sections.** `TerrainScene` wants only the 16x16x16 sections within reach of a kept light. `SectionMesher` runs the game's own `SectionCompiler` for them on one background thread.
4. **Structures.** Each section becomes one bottom-level structure (BLAS) with two geometries: opaque quads, and everything needing a texture lookup. It is compacted a few frames later. One top-level structure (TLAS) places the sections and is rebuilt only when something in it changes.
5. **Light pass.** Between solid and translucent terrain the game's main pass is ended, a full-screen additive pass runs, and a second pass continues the frame. Per pixel, a very short ray around the depth buffer's point finds the terrain quad drawn there, giving its exact normal and texture without a G-buffer. Each light in range then gets one shadow ray.
6. **Alpha and tint.** Cutout and translucent quads arrive as ray query candidates. Cutout texels block or let light through. Translucent quads tint it by the 4.3.8 rule, the alpha-weighted mean colour.

### How the structure reaches the shader

GLSL can build an `accelerationStructureEXT` from a 64-bit address. The TLAS, section table and light list therefore travel as addresses in the game's push constants (112 of 128 bytes used), and the light pass is an ordinary game `RenderPipeline` with two samplers. The alternative was our own pipeline and descriptor sets, or adding a descriptor type to the game's binding code. Both touch far more internals. The catch is that 128 bytes is nearly full; further values should go in a buffer passed by address.

### Where the geometry comes from

| Option | Why not, or why |
|---|---|
| Capture at mesh build | Vanilla and Sodium need separate hooks. Both mesh only what the camera has seen, but shadows need casters it has not. Both re-mesh when only light levels change. |
| Decode Sodium's buffers | The same gaps, and tied to a private format that changes. |
| **Our own `SectionCompiler` run (chosen)** | Works the same with either renderer and needs no Sodium mixin. Only block changes trigger it. It costs duplicate meshing, off the render thread and only near lights. |

### Lifetime and synchronisation

- The game's memory allocator was created without buffer address support, so `DeviceMemory` has its own VMA allocator with 16 MB blocks.
- Buffers and structures are released through the game's `VulkanCommandEncoder.queueForDestroy`, which runs once the submission has completed.
- Build commands go in a transient command buffer submitted with the frame. Barriers cover copy to build, build to build, and build to fragment shader.
- Compacted sizes are read in the same completion callback, so nothing waits on the graphics card.

## Game internals touched

| Class and member | Use |
|---|---|
| `VulkanFeatureSets.optionalFeatureSets` | add the feature set |
| `FrontendGpuDevice` backend, `VulkanDevice` enabled features | accessors for detection |
| `FrontendRenderPass` uniforms | accessor, to carry bindings into the second half of the main pass |
| `GameRenderer.renderLevel` -> `ProjectionMatrixBuffer.getBuffer(Matrix4f)` | the real projection, view bobbing included |
| `LevelExtractor.setBlockDirty(BlockPos, BlockState, BlockState)` | real block changes |
| `LevelRenderer.lambda$addMainPass$0`, after `executeSolid` | split the main pass |
| `VulkanCommandEncoder.allocateAndBeginTransientCommandBuffer`, `execute`, `queueForDestroy` | called, not patched |
| `SectionCompiler`, `RenderRegionCache`, `ChunkSectionLayer` face sizes | called; mesh format decoded in `SectionMesh` |
| Fabric `LevelRenderContextImpl.setRenderPass` | give later Fabric events the live pass (Fabric internal class) |

The most fragile are the synthetic lambda name with its captured locals, and the 26.4 terrain vertex format. Check both first on a game update.

## Measured

Generated land, 32 torches, render distance 8, 1920x1080, vanilla renderer, one run (`qa/runs/terrain-1`):

| | Value |
|---|---|
| Sections with geometry | 72 (19 more were empty) |
| Quads | 83,432 |
| BLAS memory | 7.1 MB, or 18.4 MB without compaction (62 % saved) |
| Shading data | 2.0 MB |
| **Per section** | **about 125 KB: 98 KB structure and 27 KB shading** |
| TLAS | 31 KB |
| All ray tracing buffers | 9.2 MB (allocator blocks reserve somewhat more) |
| Light pass, all effects | 1.26 ms |
| Light pass, opaque shadows only | 1.12 ms |
| Light pass, no shadow rays | 0.70 ms |
| GPU build, frames with work | 0.40 ms average, 0.89 ms longest |
| Background meshing | 5.7 ms per section on one thread |

So the shadow rays for 32 lights cost about 0.56 ms here, and the base 0.70 ms is the surface lookup plus the light loop. These are timestamps from one run on a fast card, with no repeats and no comparison against the shadow map path. Frame rates in the logs varied too much to quote.

## Validation layer

Khronos validation was run with core checks, then with synchronisation checks.

- It found two real faults, both fixed: a timestamp slot reused while in flight, which ended in a crash, and scratch addresses rounded up one step too far because device addresses are negative as signed numbers.
- After the fixes there were no messages in the test scene (`sync-4`, `sync-5`), the test scene with Sodium (`sodium-1`, core checks), or generated land with Sodium (`terrain-sodium-validated`, core and synchronisation).
- With our barriers removed on purpose (`sync-control`) it reported hazards, so the synchronisation checks were active.
- The layer does not see everything a shader reads through a raw address. A clean run is not proof for the light pass's reads.

## Costs kept down, and the trade-offs

- **Only sections near lights.** Memory follows lit area, not render distance.
- **Compaction.** Saves 62 % for one extra copy per build.
- **Small vertices.** Corners are 16-bit, exact to 1/1024 block, and are dropped after the build. One index buffer serves every section.
- **Rebuild, not refit.** Block changes add and remove quads, which a refit cannot do.
- **Build limits.** At most 8 sections per frame, changed ones first, so a new area fills in over several frames.
- **Early out.** Lights out of range or behind the surface cast no ray.
- **Scratch memory** is given back after a quiet spell. Sections no longer lit are kept for 600 frames, so walking back is free.

Not built, but worth trying, cheapest first:

1. Per-tile light lists, so a pixel does not loop over all 32 lights. This targets the 0.70 ms base cost.
2. Merging flat opaque quads into larger ones for tracing. Fewer triangles, but the surface lookup then needs another source for the texture.
3. Half resolution shadow rays with a depth-aware upscale. Softens texel edges, so only as a low setting.

Alternatives considered: a ray tracing pipeline needs shader tables and raw Vulkan for no gain over ray queries here. Marching a voxel grid needs no hardware support, but loses stairs, fences and leaves without much extra work.

## Moving it into the real mod

Both ways of making shadows should answer the same question: how much of this light, and in what colour, reaches this point. The rest of the mod should not know which one is active.

```java
interface ShadowProvider {
    boolean isAvailable();
    String unavailableReason();
    void blockChanged(BlockPos pos);
    void lightsChanged(List<Light> lights);
    void update(FrameContext frame);
    void bind(RenderPass lightPass);
    void close();
}
```

- `ShadowMapProvider` is what the mod does now, and is the default whenever ray tracing is unavailable or turned off. `RayQueryProvider` wraps `TerrainScene` and `AccelerationStructures`.
- The light shader is compiled in two variants with one shared function, `vec3 lightReaching(Light light, vec3 position, vec3 normal)`. Colour, falloff and blending stay common, so both paths look alike.
- Choose the provider at start-up and on a settings change. If one fails at run time, log it, close it and switch to shadow maps.
- **Carries over nearly as is:** `RayTracingSupport`, `DeviceMemory`, `SectionMesh`, `SectionMesher`, `AccelerationStructures`, `TerrainScene`, the mixins for features and block changes, and the ray functions in the shader.
- **Replace with the mod's own:** `BlockLights`, `RayTracedLights`, the brightness and falloff constants, and the main pass split if the mod already has one.

## Known gaps

- **Entities and block entities** (mobs, players, chests, signs) cast no ray traced shadow, and are lit using the depth buffer's slope and a flat grey instead of their texture. The likely design is one extra structure rebuilt each frame from entities near a light, with its own instance mask. Its cost is unknown. The simpler first step is to keep shadow maps for entities.
- **Water** counts as tinted glass, which darkens lake beds noticeably. It probably needs its own, weaker rule.
- Texture lookups in rays use the top mip level.
- Texel alignment assumes 16 pixels per block. Higher resolution packs need the real sprite size.
- The normals debug view shows a thin dotted line of misread pixels where the platform meets the grass. It was not visible in the lit pictures.
- Improved transparency mode, other dimensions and joining a second world have not been run.
- There are no unit tests. `SectionMesh` packing and the alignment helper are the obvious first ones.

## Platform risks

Only the first row has been tested. The rest is from general knowledge and needs checking on real machines.

| Platform | Expectation |
|---|---|
| Linux, AMD RDNA 4, RADV | works |
| Linux, other AMD, Nvidia, Intel Arc | should work where the driver offers ray query; older AMD ray hardware will be slower with alpha-tested geometry |
| Windows, Nvidia RTX, AMD RX 6000 and newer, Intel Arc | the same extensions and bundled LWJGL natives; different shader compilers are the main risk |
| Nvidia GTX 10 and 16 | some drivers offer these extensions in software, so detection may say yes on a slow card; the player needs an off switch |
| macOS (MoltenVK) | plan on no ray query, so shadow maps |
| OpenGL, any system | inert; checked, with the reason logged |

A device missing an extension was simulated (`missing-1`): the game starts normally and reports which one is missing.

## Repeating the runs

`rt-spike/qa/go.sh <label> scene|terrain [--validation] [--sync-validation] [--layer-path DIR] [--extra-jar JAR] [--api opengl]`

It builds, then runs a client on a virtual display. Output goes to `rt-spike/qa/runs/<label>/`, which git ignores.
