# Optimization opportunities

Places where v6 does more work than it needs to, and what could be done instead with little or no change to the picture.

**This is static analysis.** Nothing was profiled. Counts and memory sizes are worked out from the code; effects are estimates and are described as large, medium or small. Measure before and after each change.

Line numbers refer to v6 at `b71936c5`. Kotlin files are under `src/main/kotlin/net/typho/vibrancy/`. "Fault *n*" refers to [ADOPTION-PLAN.md](ADOPTION-PLAN.md).

## State in this fork

Everything below this section describes upstream v6 and stays as it was written. This table is kept up to date. The details are in [changes/port-26.4.md](changes/port-26.4.md) and [changes/performance-sweep.md](changes/performance-sweep.md).

| # | State | Notes |
|---|---|---|
| 1 | Done in the port | Limit of 400, sorted by distance. Lights past the limit do not fade |
| 2 | Done in the port, extended in the sweep | Entities are collected once per frame. Batches now keep them apart by light |
| 3 | Done in the port | |
| 4 | Partly | No colour on solid maps, and maps are pooled. Every light still has the same resolution and 32 bit depth |
| 5 | Done in the port | |
| 6 | Not done | See "Remaining" |
| 7 | Done in the port, simplified in the sweep | The entity's id is a field of its render state |
| 8, 9, 10 | Done in the port | |
| 11 | Done in the sweep | Pipelines are found by format and options, without building strings |
| 12, 13 | Done in the port | |
| 14 | Not done | |
| 15 | Done in the port | Regions hold no sky light data. The sky maps are made when sky light is first drawn |
| 16 | Not done | A light's map is drawn again as a whole |

### Remaining

- **6, entity maps only on change.** A render state changes every frame even for an animal that stands still, for example in its age, and its fields differ per entity type and per mod. No signature made from them is safe. The finished vertices could be compared, but they are relative to the camera, and a texture can change without them. That comparison costs about as much as drawing does since the sweep.
- **Unchanged entity models are built again**, for the same reason. This is the largest part of what entities still cost, and it is the game's own model code.
- **Many lights with terrain shadows.** Each light has its own map, so each needs its own descriptor set, and that is most of the processor time with 81 lights. Entity shadows of all lights now share a texture. Doing the same for terrain would remove it, but maps would need places in an atlas that are given out and taken back.
- **Smaller maps for distant lights** and 16 bit depth, from item 4.
- **14 and 16**, as described below.

## Where the time goes

For every raytraced light in every loaded region, each frame, v6:

1. searches for nearby entities and block entities, whatever the distance (`Vibrancy.kt:343-347`);
2. redraws the entity map if the light is within 32 blocks and has entities, once per face;
3. draws all solid terrain sections in the light's range again, if any of them is visible.

Total cost therefore grows with the number of lights loaded, not the number that matter on screen. The first four items below address that.

## Summary

| # | Change | Expected effect | Quality risk |
|---|---|---|---|
| 1 | Limit and sort lights globally | Large with many lights | Low, distant lights only |
| 2 | Skip entity work for distant or hidden lights | Large with many lights (CPU) | None to low |
| 3 | Confine each light's draw to the area it reaches | Large (GPU) | None |
| 4 | Smaller, pooled shadow maps | Large (memory) | Low |
| 5 | Cull geometry per shadow map face | Medium to large | None |
| 6 | Redraw entity maps only on change | Medium | None |
| 7 | One lookup table for render states | Medium with many entities | None |
| 8 | Notify only nearby regions of section changes | Medium while loading | None |
| 9 | Global, distance-ordered update budget | Medium (smoothness) | None |
| 10 | Bounded subtle light updates | Medium while loading | None |
| 11 | Cache shader locations and shared state | Small to medium (CPU) | None |
| 12 | Animated tint: redraw only what changed | Prevents a future cost | None |
| 13 | Drop the extra vertex normal | Medium (memory) | Needs care |
| 14 | Smaller extra atlases | Medium (memory) | None |
| 15 | Do not allocate sky light data while off | Small (memory) | None |
| 16 | Incremental map updates | Small to medium | None |

## Details

### 1. Limit and sort lights globally

- **Where:** `storage/BlockLightStorage.kt:267`, `Vibrancy.kt:357`.
- **Today:** every light with a visible section is drawn. There is no maximum and no distance test.
- **Change:** build one list for all regions, cull, sort by distance and keep the nearest *n*. Fade the last few so lights do not pop. 4.3.8 does this in `RayPointLightType.kt` with 400 lights, or 200 on weak hardware.
- **Effect:** large in caves, the Nether and large bases; none in open country.
- **Risk:** distant lights disappear when the limit is reached. Fading hides most of it.

### 2. Skip entity work for distant or hidden lights

- **Where:** `RaytracedLight.kt:499-514`, called for every light by `Vibrancy.kt:346`; `RaytracedLight.kt:516-523`.
- **Today:** each light queries the level for entities and filters the block entities of nearby chunks every frame, even when far away or culled. The result is used for shadow maps only within 32 blocks.
- **Change:** test distance and visibility first. Then collect entities once per frame into a grid by section, and let each light read its own cells.
- **Effect:** large on the CPU with many lights.
- **Risk:** the same list also drives light on entities (`renderDynamic`), so that needs its own, longer distance or it will stop at 32 blocks.

### 3. Confine each light's draw to the area it reaches

- **Where:** `RaytracedLight.kt:466-494`, `shaders/raytraced_light/render.fsh`.
- **Today:** the draw list covers every section that the light's box touches, up to 27 for a radius of 16. Each covered pixel runs the full shader, with six texture reads, even beyond the radius, where the result is black.
- **Change:** in order of ease:
  1. set a scissor rectangle to the light sphere's bounds on screen;
  2. leave out sections that are not visible or do not touch the sphere;
  3. return early in the shader when the distance exceeds the radius or the surface faces away;
  4. leave out faces that point away from the camera.
- **Effect:** large on the GPU, most of all for small lights such as furnaces.
- **Risk:** none if bounds are conservative. An early return must come after the derivative calls in `alignPixel`.

The `big_shot_v5` branch takes another route: one terrain pass that loops over the lights assigned to each section (`raytraced_point.fsh`). That removes repeated geometry entirely, but needs shadow maps in an array or atlas. It is worth considering if the renderer is being restructured for Vulkan.

### 4. Smaller, pooled shadow maps

- **Where:** `RaytracedLight.kt:83`, `util/ShadowMap.kt:16`.
- **Today:** every light creates an 864 x 144 colour and depth map at once. At 4 bytes each, that is 995,328 bytes, about 0.95 MiB. With translucent and entity maps it is up to about 2.85 MiB per light. A thousand loaded torches use about 0.95 GiB at minimum. The memory is held for every loaded light, near or far.
- **Change:**
  1. remove the colour texture from the solid map. `render.fsh` reads only its depth; the debug preview is the one other user;
  2. allocate from a shared pool and release maps of lights that have not been drawn for a while;
  3. use 72 or 36 texels per face for distant or small lights;
  4. consider 16-bit depth, since the range is at most 16 blocks.
- **Effect:** large memory saving. Step 1 alone halves the solid map.
- **Risk:** low. Resolution changes should be keyed to distance with some margin, so a light does not switch back and forth.

### 5. Cull geometry per shadow map face

- **Where:** `RaytracedLight.kt:366-383, 406-417`, `shadow_map.fsh`.
- **Today:** all sections in range are drawn six times, once per face, and the fragment shader discards what falls outside. The vertex work is six times what is needed.
- **Change:** sort sections into the faces they can touch when the draw list is built, set a viewport or scissor per face, and skip empty faces. A scissor also removes the face discard. The alpha cutoff discard would remain, so fully solid blocks need their own shader without it before the GPU can use early depth testing.
- **Effect:** medium to large while blocks change or chunks load; also helps entity maps, which redraw every frame.
- **Risk:** none if the sector test is conservative. Best done together with fault 17.

### 6. Redraw entity maps only on change

- **Where:** `RaytracedLight.kt:297-345`, `BlockLightStorage.kt:175-189`.
- **Today:** a light with any entity in range redraws its map every frame, on or off screen. A chest that never opens counts.
- **Change:** skip culled lights. Keep a cheap signature of what was drawn (entity ids, positions, animation state) and skip when unchanged. If a safe signature is hard, update lights beyond about 16 blocks every second frame.
- **Effect:** medium near storage rooms and mob farms.
- **Risk:** none with a correct signature; slight stutter in distant shadows with the frame-skipping version.

### 7. One lookup table for render states

- **Where:** `storage/EntityShadowBuffer.kt:382-390, 416-424`.
- **Today:** finding an entity's render state is a linear search. Entities without one are searched again for every light, because `computeIfAbsent` does not store null results.
- **Change:** build a map from entity id, and from block position, once per frame. Remember misses.
- **Effect:** medium with many entities and lights.
- **Risk:** none.

### 8. Notify only nearby regions of section changes

- **Where:** `Vibrancy.kt:327-336`, `BlockLightStorage.kt:73-166`.
- **Today:** each changed section is passed to every loaded region, which loops over all its lights.
- **Change:** a light reaches 16 blocks, so only the region containing the section and its direct neighbours can be affected. Look those up directly.
- **Effect:** medium while chunks load.
- **Risk:** none.

### 9. Global, distance-ordered update budget

- **Where:** `BlockLightStorage.kt:191-207`.
- **Today:** each region updates one light per frame, the first it finds. Fifty busy regions mean fifty updates in a frame, while one region with thirty new lights takes about sixty frames (a collect and a draw for each).
- **Change:** one queue for all regions, nearest and visible first, limited by number or measured time. Collecting is cheap compared with drawing and can have its own limit.
- **Effect:** steadier frame times, and nearby lights appear sooner. 4.3.8's `SortedAsyncTask.kt` orders its work the same way. Related: `1fb45cfb` on `wedges_again` defers regions until a changed section is visible.
- **Risk:** none.

### 10. Bounded subtle light updates

- **Where:** `storage/SubtleLightSection.kt:99-127`, `BlockLightStorage.kt:213-227`.
- **Today:** every changed section is rebuilt in the same frame with no limit. Each rebuild makes 5,832 `getBlockState` calls through the level and allocates a new direct buffer of 17,496 bytes.
- **Change:** read the section's block storage directly, ask `maybeHas` first so that empty neighbours are skipped, reuse one buffer, and put the updates in the queue from item 9. Add a render distance like 4.3.8's six chunks.
- **Effect:** medium while chunks load.
- **Risk:** none for the updates; the render distance removes far glow.

### 11. Cache shader locations and shared state

- **Where:** `glGetUniformLocation` calls marked `TODO` throughout `RaytracedLight.kt`; `bindUniforms` at 144-161; sampler lookups at 432-438 and 525-538.
- **Today:** names are looked up as strings for every light and region.
- **Change:** store locations per program, or put per-light values in one uniform buffer. Vulkan needs the second anyway, so the port may already cover this. Fetch samplers once.
- **Effect:** small to medium on the CPU, depending on driver.
- **Risk:** none.

### 12. Animated tint: redraw only what changed

- **Where:** `BlockLightStorage.kt:177-185`.
- **Today:** a light with animated translucent blocks would redraw both its maps every frame. Fault 7 currently prevents this from ever running.
- **Change:** when fixing fault 7, redraw only the translucent map, and only when the animation frame changes.
- **Effect:** avoids a large new cost beside water and portals.
- **Risk:** none.

### 13. Drop the extra vertex normal

- **Where:** `normal/CompactChunkVertexMixin.java`.
- **Today:** each terrain vertex grows from 20 to 24 bytes, so all terrain uses 20% more vertex memory and bandwidth, lit or not.
- **Change:** derive the normal from screen-space derivatives of the position in the light pass, or from Sodium's facing groups for axis-aligned faces.
- **Effect:** medium memory saving. It would also remove the most fragile mixins in the mod, which makes Sodium updates easier.
- **Risk:** flat surfaces give the same result. Derivatives can be noisy at grazing angles and at triangle edges, and the sign must be fixed using the camera direction. Compare images before adopting. Check that hardware ray tracing does not rely on the stored normal.

### 14. Smaller extra atlases

- **Where:** `atlas/AtlasManagerMixin.java`, `Vibrancy.kt:276-286`.
- **Today:** the transmission atlas is a full copy of the block atlas, with mipmaps, for 13 textures that differ. The material atlas is the same size, although only its red channel is read.
- **Change:** store the material atlas in one channel. For transmission, keep the block atlas as the default and use the extra one only for the sprites that need it.
- **Effect:** medium memory saving, larger with high-resolution packs.
- **Risk:** none if the choice is made while building draw lists. It does add a condition to the shader otherwise. Other uses of the material channels should be ruled out first.

### 15. Do not allocate sky light data while off

- **Where:** `storage/RenderRegionMixin.java:51-52`, `SkyLight.kt:40`.
- **Today:** two draw lists of 3,584 entries are allocated for each region (roughly 115 KB, estimated at 16 bytes an entry), and opening the debug screen allocates the 4096 x 4096 map.
- **Change:** create both on first use.
- **Effect:** small, but free.
- **Risk:** none.

### 16. Incremental map updates

- **Where:** `RaytracedLight.kt:80`, an upstream TODO.
- **Today:** loading one more section near a light redraws its whole map.
- **Change:** if a section was only added, draw it into the existing map without clearing. Changed or removed sections still need a full redraw.
- **Effect:** small to medium while loading.
- **Risk:** none if additions are detected reliably.

## Ideas from other upstream work

| Idea | Source | Assessment |
|---|---|---|
| Look up the light list per vertex instead of per pixel | `bc9b95ee`, `big_shot_v5` | Relevant if lights are drawn in one pass |
| React only to visible changed sections | `1fb45cfb`, `wedges_again` | Good, combine with item 9 |
| Shadow radius smaller than light radius | 4.3.8 `rayLightShadowRadius`, default 6 | Cheap, but far casters lose their shadows. Suited to a low quality setting |
| Culling modes for subtle lights | 4.3.8 `SubtleLightCullingMode.kt` | Not needed, v6 reuses Sodium's culled geometry |
| Persistent buffer mapping | `e8850f61`, `grid_point_lights` | Upstream's commit message reports no gain |

## Suggested order

Items 7, 8, 11 and 15 are small and safe. Items 1 and 2 then bring the largest gain for the effort, followed by 3 and the first step of 4. Items 5 and 9 belong with the shadow map rework that fault 17 calls for. Leave 13 and 14 until the 26.4 port and the ray tracing design have settled.
