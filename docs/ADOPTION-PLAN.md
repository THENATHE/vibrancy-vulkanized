# Adoption plan

What to bring from Vibrancy 4.3.8 into the v6 base, in order, and which v6 faults to fix along the way. Background is in [UPSTREAM-COMPARISON.md](UPSTREAM-COMPARISON.md), including why "4.3.8" means two different commits:

- **release** = `b8ea42a3`, the source closest to the published jar
- **tip** = tag `upstream-4.3.8-reference` (`2429b5dc`)

Line numbers refer to v6 at `b71936c5`. The port to 26.4 will move them. All findings are from reading the code and none has been reproduced in game.

Sizes are estimates of the amount of change: **S** is under about 150 lines, **M** about 150 to 600, **L** more than that.

## Part 1: v6 faults

### Certain

These follow directly from the code.

| # | Where | Fault | Fix |
|---|---|---|---|
| 1 | `storage/RaytracedLight.kt:174-176` | Section range uses `/ 16`, which rounds toward zero. At negative coordinates the lowest sections can be missed, so shadows and lit surfaces are missing. `collectDynamic` already uses `shr 4`. | Use `shr 4` |
| 2 | `shaders/raytraced_light/shadow_map_dynamic.vsh:19-20` | Radius 16 and offset 0.5 are fixed, but `render.fsh:47` multiplies the stored depth by the light's real radius. Entity shadows are wrong for any light with another radius (furnaces use 4) and slightly wrong for any other offset (torches, lanterns). | Pass the real values |
| 3 | `RaytracedLight.kt:297-298` | The entity map is redrawn only while entities are present. When the last one leaves, its shadow stays. | Clear once when the list becomes empty |
| 4 | `BlockLightStorage.kt:176` | Beyond 32 blocks the entity map stops updating but is still sampled, so an entity's shadow freezes. | Clear or stop sampling beyond the limit |
| 5 | `RaytracedLight.kt:387` | The translucent map is redrawn only if translucent geometry exists. After the last stained glass is removed the tint stays. | Release the map when no longer needed |
| 6 | `BlockLightStorage.kt:191-207, 267` | A new light is collected in one frame and its map drawn in a later one, but it is rendered in between. The unwritten map is sampled. | Do not render a light until its map has been drawn |
| 7 | `render/SpriteContentsMixin.java:34-79` with `RaytracedLight.kt:190` | The "meaningfully animated" flag is set only on the copied transmission sprite, while the code checks the sprite reported by Sodium, which comes from the block atlas (checked in the bytecode of Sodium 0.9.4 for 26.1.2). Animated tints therefore never update. | Compute the flag on the original sprite. See the optimization notes first: fixing this alone would redraw whole maps every frame |
| 8 | `SpriteContentsMixin.java:57` | The inner loop runs to `width` instead of `height`. | Use `height` |
| 9 | `BlockLightInfoLoader.kt:43-48` | `json.mergeFrom(parent)` writes the parent's values over the child's, so a child cannot override anything. | Merge the child over a copy of the parent |
| 10 | `BlockLightInfoLoader.kt:32` | Merging a JSON object over a plain value throws a cast error, for example when one pack uses `"brightness": 1` and another uses the state form. | Replace when the types differ |
| 11 | `BlockLightInfoLoader.kt:40-47` | `loadFile` adds to the map inside `computeIfAbsent`. If the parent has not been loaded before the child, Java throws `ConcurrentModificationException`. The shipped `candle` / `white_candle` pair avoids it only when files are visited in name order. | Look up, then insert |
| 12 | `BlockLightInfoLoader.kt:41-63`, `BlockLightType.kt:83, 126` | One malformed file or unknown field fails the whole resource reload. | Log and skip that file |
| 13 | `assets/create/rtx/block_lights/`, `resource_packs/glowing_ores/` | Old folder, never loaded. | Load the old format, or convert the files. Create's blaze burner brightness is above v6's limit of 1 |
| 14 | `BlockLightStorage.kt:122-133` | Subtle light data is never removed when a section's last subtle light goes, and light does not enter neighbouring sections without one. | Remove empty entries and create entries for neighbours |
| 15 | `render/LightmapRenderStateExtractorMixin.java:20` | The End flash is removed from the lightmap although the sky light that would replace it is off. | Apply only while sky light is active |
| 16 | `debug/VibrancyDebugInfo.kt:116-126` | The debug screen touches `SkyLight`, which allocates its 4096 x 4096 map (about 128 MiB if colour and depth are both 4 bytes) for a feature that is off. Its shadow map count also omits entity maps, giving a false warning. | Create the map on first use; correct the count |
| 17 | `raytraced_light/shadow_map.vsh`, `shadow_map_dynamic.vsh`, `include/shadow_map.glsl` | The vertex shader divides by distance itself and outputs `w = 1`. Triangles crossing a face's plane cannot be clipped correctly, and values are interpolated without perspective. Visible severity not verified. | Output homogeneous coordinates and let the GPU divide |
| 18 | `raytraced_light/render.fsh`, `subtle_light/render.fsh` | No fog, so light on distant terrain shows through it. | See item A3 |
| 19 | `RaytracedLight.kt:504` | The chunk search for block entities is limited to 8 blocks while the radius can be 16. Block entities in farther chunks cast no shadow. | Use the real radius |
| 20 | `storage/EntityShadowBuffer.kt:108` | `println` on every resize. | Use the logger |

Dormant sky light code, relevant only when it is switched on:

| # | Where | Fault |
|---|---|---|
| 21 | `SkyLight.kt:195-198` | Facing ordinals are combined with `or` as if they were bits, and the Z case uses `NEG_Y` |
| 22 | `SkyLight.kt:51-59, 201-203` | The `passes` argument is not used for drawing, so the "translucent" map receives solid geometry |
| 23 | `storage/RenderRegionMixin.java:146-157` | The draw list is not cleared when the facing mask changes, and the camera position it depends on is not part of the cache check |

### Suspected

These depend on driver, Sodium or Minecraft behaviour that was not checked.

| # | Where | Concern |
|---|---|---|
| S1 | `BlockLightStorage.kt:60-71`, `RenderRegionMixin.java:90-107` | When Sodium moves geometry in its buffers, lights in that region are only marked for a later rebuild, one per frame. Until then they draw with old offsets. Lights in neighbouring regions that use the same geometry are not marked at all. Possible flashes of wrong geometry. |
| S2 | `EntityShadowBuffer.kt:104-116` and its mapped buffer | The buffer is written while earlier frames may still be reading it. No per-frame copy or fence was found. |
| S3 | `EntityShadowBuffer.kt:382-390` | Only entities prepared for the screen are found, so those behind the camera probably cast no shadow. |
| S4 | `EntityShadowBuffer.kt:428-431` | The region lookup is cast without a null check. |
| S5 | `EntityShadowBuffer.kt:105-107` | Rounding when the buffer grows may leave it a few vertices short. |
| S6 | `atlas/AtlasManagerMixin.java:83` | A worker waits with `.get()` for the block atlas. With very few worker threads this could deadlock. |
| S7 | `Vibrancy.kt:253-260` | The copied transmission sprite shares its image object with the original. Closing both may free it twice. |
| S8 | `include/pixel_alignment.glsl:7-9` | Division by a determinant that can be zero for edge-on faces, giving invalid colours. |
| S9 | `RaytracedLight.kt:435` | Depth is sampled with linear filtering and the faces have no border between them, so neighbouring faces can mix at their edges. |
| S10 | `collection/BlockMixin.java:22` | Checks the block itself, while the matching Sodium mixin checks its neighbour. One is probably wrong. |
| S11 | `SubtleLightSection.kt:72` | Three-channel 8-bit textures are often unsupported on Vulkan. Four channels are safe. |
| S12 | `BlockLightStorage.kt` | Lights in unloaded chunks appear to remain until the whole region is freed. |

## Part 2: What to adopt

### Priority A: needed for a usable release

**A1. Configuration and a master switch.** Size M.
Source: tip, `VibrancyConfig.kt`, `VibrancyModMenuCompat.kt`, and the existing entries in `vibrancy/lang/`. v6 cannot be tuned or turned off, and the fallback renderer and hardware ray tracing both need settings. Low-end detection must use the device name from the active backend instead of an OpenGL string. Drop options that no longer apply. Fix the three screen errors noted in the comparison. Decided, see D1.

**A2. Light limit and distance ordering.** Size S.
Source: `block/impl/RayPointLightType.kt` (release lines 47-52). Cull, sort by distance, take the nearest *n*. In v6 lights are stored per region, so a global list has to be built first. This is also the largest optimization.

**A3. Fog.** Size S.
Source: `fogFade` in Big Shot Lib's `fog.glsl` (MIT) and its use in `include/fragment.glsl`. Use Minecraft's own fog functions and fog uniforms directly; the library is not needed.

**A4. Tolerant loading and the 4.3.8 resource format.** Size M.
Source: tip, `block/BlockLightInfoLoader.kt`, `BlockLightRegistry.kt`. Read `rtx/block_lights/by_block/` and `by_block_tag/`, treat `vibrancy:raytraced_point` as `vibrancy:raytraced`, and accept `flicker`, `shape` and `offset`. This restores existing packs, Create data, glowing ores and coloured candles. A specific block file should win over a tag. Decided, see D4.

**A5. Missing block data.** Size S.
Restore amethyst cluster, crying obsidian, enchanting table and the 15 coloured candles.

**A6. Entity shadow limits.** Size S.
Source: `RayPointLightType.kt` (release lines 56-62). Limit by distance and number of lights, and skip the beacon beam and glint textures (tip, `Vibrancy.kt:58-63`). Turn off vanilla blob shadows only while the feature is on (`EntityRenderDispatcherMixin.java`).

### Priority B: closes the visible gap to 4.3.8

**B1. Sky light.** Size L.
Source: **release or `8da934c2`**, `sky/`, `SkyLightBlockMeshCollector.kt`, `shaders/sky/overworld/`. Take the behaviour: colour and weather response, the 15 degree tilt, settings per dimension, resolution and distance options. Do not take the per-chunk meshes; v6's approach of drawing Sodium's regions is cheaper to maintain, once faults 21-23 are fixed.

One limit needs a design decision by whoever builds it: Sodium's buffers hold only loaded sections, and v6 skips sections it considers invisible, so shadow casters outside the view need separate thought.

**B2. Light on translucent terrain.** Size M.
4.3.8 draws solid and translucent faces with the same light. In v6 this means a second pass after translucent terrain. Blending order needs care.

**B3. Subtle light range, shape, offset and neighbours.** Size M.
Source: tip, `SubtleLightStorage.kt`, `SubtleLightInfo.kt`. Range and neighbour handling matter most. Shape and offset do not map directly onto one texel per block.

**B4. Flicker.** Size S.
Source: tip, `applyLight` and `hash4` in `include/fragment.glsl`. Compute it once per light on the CPU instead of per pixel. The result is the same because it depends only on light position and time.

**B5. Specular options.** Size S.
On/off, strength and exponent from `VibrancyConfig.kt` and `include/fragment.glsl`.

**B6. Startup checks.** Size S.
Source: `Vibrancy.kt` in the tip. Replace the storage buffer test with checks for what each rendering path needs, and choose the fallback instead of disabling the mod.

### Priority C: optional

**C1. Sable, Flywheel and Create behaviour.** Size M each. Depends on 26.4 versions existing. Deferred, see D2.

**C2. Texel-exact shadows as a quality option.** Size L. Source: tip, `blit.fsh`, `VoxelGridBuffer.kt`. Largely overtaken if hardware ray tracing works. The grid idea may still serve a software path. Fix its flaws first (below).

**C3. Inventory lights.** Size L. Source: **release only**. The GUI code it hooks was replaced, so this is a rewrite of the idea. It was off by default and upstream removed it. Dropped, see D3.

**C4. Worker threads.** Size M. Source: `VibrancyThreadPool.kt`, `SortedAsyncTask.kt`. Useful for section scans if they show up in profiling.

### Do not copy

- `SubtleLightStorage.kt:188` (tip): `println(chunk.x++)`, which also changes the value.
- `blit.fsh` (tip): `isInGrid` uses `any` where `all` is needed, and each ray step searches every grid cell.
- `VoxelGridBuffer.kt`: quad ranges are stored in 16 bits and can overflow.
- `EntityRenderingUtil.kt`: a rendering error in one entity stops the game.
- `RayPointLightStorage.shouldCollectMeshGeometry`: scans every light for every section.
- Big Shot Lib as a dependency. v6 removed it on purpose.

## Part 3: Decisions

These were open when the plan was written. The project owner's answers are from 2026-12-21.

| # | Question | Answer | State |
|---|---|---|---|
| D1 | Which config screen? | Our own, without a config library | Built, see [settings and resources](changes/settings-and-resources.md) |
| D2 | Support Sable, Flywheel, Create? | Later, not now | Planned, not built (below) |
| D3 | Bring back inventory lights? | No. Dropped on purpose | Closed |
| D4 | Keep reading the 4.3.8 resource format? | Yes | Built |
| D5 | Declare Iris incompatible? | Yes | Done in `fabric.mod.json` |
| D6 | Keep the two global look changes? | As settings | Built. Both also follow the master switch |
| D7 | Reduce vanilla block light where coloured light applies? | A setting instead: leave vanilla light alone (default), or smooth it the way a shader would. Only the picture may change, never the light levels the game uses | Built, see [rendering features](changes/render-features.md) |
| D8 | Where does the publish task point? | Not asked | Settled by the port, which removed the publishing setup and the link to upstream's issue tracker |
| D9 | Add a tag for the real 4.3.8 release? | Not asked | `upstream-4.3.8-release` exists |

Also decided:

- Hardware ray tracing is a setting and is off by default.
- Entity shadows stay shadow maps for now. A later option may let players choose ray traced ones. The setting for it is reserved.
- 4.3.8's config file, `config/vibrancy.json`, is not imported. It is left untouched.
- The normal order of resource packs decides between light files for tags and for blocks: a tag file in a higher pack wins over a block file in a lower one. Inside one pack the block file wins.
- The material texture of the copper block stays the one that matches the other copper stages (`exposed_copper` and so on), in place of v6's different `copper_block.png`.

### Planned, not built

- Sable
- Flywheel
- Create

There is no code for them and no dependency on them.
