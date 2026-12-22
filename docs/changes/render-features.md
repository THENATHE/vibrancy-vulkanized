# Rendering gaps closed after the 26.4 port

This record covers the features that the port left open in `port-26.4.md`: light on translucent surfaces, the strength of water, sky light on pale blocks and on entities, specular and flicker options, tinted entity shadows, the range of subtle lights, the light limit, and a smooth mode for the game's own light. Everything here belongs to the shadow map renderer, works without ray tracing and is the same code on OpenGL and Vulkan.

- Fork base: `411cad9b`
- 4.3.8 release: `b8ea42a3` (tag `upstream-4.3.8-release`), called "release" below
- 4.3.8 tip: `2429b5dc` (tag `upstream-4.3.8-reference`), called "tip" below

Kotlin paths starting with `render/` are in `src/main/kotlin/com/thenathe/vibrancyvulkanized/`, those starting with `storage/` and the file names without a folder in `src/main/kotlin/net/typho/vibrancy/`. Mixins are in `src/main/java/net/typho/vibrancy/mixin/`, shaders in `src/main/resources/assets/vibrancy/shaders/`.

## Added

| What | Where | How it works |
|---|---|---|
| Light on water, glass and other translucent terrain | `render/VisibleTerrain.kt`, `storage/RaytracedLight.kt`, `storage/SubtleLightSection.kt`, `SkyLight.kt`, define `TRANSLUCENT` in the light shaders | All three kinds of light are drawn once more after translucent terrain. Such surfaces are also lit when the light is behind them. Water inside of boats stays out, by the game's own mask |
| The same with improved transparency | `mixin/render/LevelRendererMixin.java`, `render/TranslucentDepth.kt`, `surface_depth/` | The game then blends all translucent surfaces at once and never writes their depth. The light gets a pass of its own afterwards, which first draws the depth of these surfaces so that only the nearest is lit |
| Sky light on entities | `SkyLight.renderEntities`, `sky_light/render.vsh` | With shadows from terrain and from other entities. Fades out over the last quarter of `skyLightEntityShadowDistance`, as entities beyond it are not collected |
| Tinted shadows of translucent entities | `render/EntityShadowMaps.kt`, `render/SkyShadowMapProvider.kt` | Nearly opaque texels cast a shadow as before, the rest goes into a tint map. These maps exist only while such an entity is near a light. Player skins always count as solid |
| Highlights on armour and golems | `render/EntityMaterials.kt` | A resource pack can provide `textures/rtx/material/entity/x.png` for `textures/entity/x.png`. Metal armour and iron and copper golems without one use the red channel of their own texture |
| Specular switch and exponent | `VibrancySettings`, `raytraced_light/render.fsh` | |
| Flicker of subtle lights | `BlockLightType.kt`, `render/SubtleLightAtlas.kt`, `subtle_light/` | `flicker` in a subtle light's file, 0 to 1. Kept in the alpha channel of the light grid. Redstone torches and candles have it |
| Fade at the light limit | `render/LightLimit.kt` | With more lights than `maxRaytracedLights`, the last tenth gets darker with rank, and changes take half a second. Nothing changes below the limit |
| Hiding the game's round entity shadows | `render/VanillaEntityShadows.kt` | Only under entities that a light gives a real shadow, and in step with how strong that light is there. In the dark they stay |
| Smooth vanilla light | `render/VanillaLight.kt`, `render/SmoothedLight.kt`, `light/` mixins | See below |

### Settings

| Field in `VibrancySettings` | Id in the config file | Type | Default |
|---|---|---|---|
| `specularEnabled` | `specularReflections.enabled` | Boolean | `true` |
| `specularExponent` | `specularReflections.exponent` | Float | `1` |
| `hideVanillaEntityShadows` | `entityShadows.hideVanillaShadows` | Boolean | `true` |
| `skyLightOnEntities` | `skyLights.onEntities` | Boolean | `true` |
| `translucentLightEnabled` | `general.translucentLight` | Boolean | `true` |
| `vanillaLight` | `appearance.vanillaLight` | `VanillaLightMode` (`UNCHANGED`, `SMOOTH`) | `UNCHANGED` |

All of them can be changed at any time. A change of `vanillaLight`, or of `enabled` while it is `SMOOTH`, builds the terrain again.

### Smooth vanilla light

Sodium stores the game's light in the vertices of terrain. In smooth mode that value is replaced while a section is built: every block's light is averaged with that of the blocks around it, leaving out solid ones and those that light can't get to from there, and vertices blend between these averages. The streaks and the bright spot around lamps turn into even falloffs.

- Only the vertices change. Light levels, spawning, crops and everything else that asks the game for light see the same as always.
- There is no cost per frame and no memory on the graphics card. Sections take somewhat longer to build, on Sodium's builder threads.
- Ambient occlusion is untouched.
- In `UNCHANGED`, or with the mod switched off, the mixins return before doing anything.
- Entities, particles and block entities keep the light level of the block they are in.

A light volume read per pixel was the alternative. Blending between blocks per pixel gives what the game's smooth lighting already does per vertex, so it would need the same averaging on top, plus textures for thousands of sections and a changed terrain shader.

## Changed

| What | Before | Now |
|---|---|---|
| Water in the way of light | Tinted as much as stained glass, lake beds nearly black | A quarter of that (`WaterTransmission.STRENGTH`). Stained glass is as before |
| Blending of sky light | Added, so sand and stone went white at noon | `screen`: the brighter a surface already is, the less it gains. The strength in `sky_lights/overworld.json` is still 0.6, `skyLightBrightness` scales it |
| Fog | Weighted by the alpha of the fog colour, which Sodium 0.9.4 does not do | Exactly Sodium's fog, including its spherical fog option |
| Sections that fade in | Light was there at full strength at once | Light fades in with the section (`include/section_fade.glsl`) |
| Reach of subtle lights | Their own block and half of the next | Two blocks from the middle, see `render/SubtleLightFalloff.kt` |
| Where subtle light is read | At the surface, half of it from inside the block | Half a block in front, so it no longer shows on the far side of a wall |
| Push constants | Block light 48 bytes, subtle light 32 | 64 and 48. The optional `uvec4` of a shadow provider still comes last |

### The water rule, for other shadow providers

The rule is applied to the water sprites of the transmission atlas when it is built (`atlas/AtlasManagerMixin.java`), not in a shader. Whatever reads `mix(colour, white, alpha)` from that atlas has it already. **A provider must not weaken water a second time.**

## Adopted from 4.3.8

| What | Upstream | Differences |
|---|---|---|
| Light on translucent faces | Behaviour of the release and the tip | Drawn after the game's translucent terrain, in place of separate meshes |
| Specular on/off, strength, exponent | `VibrancyConfig.kt`, `neo/shaders/include/fragment.glsl` (tip) | Uses v6's highlight, so the numbers are not comparable. Defaults look like v6 |
| Range and neighbours of subtle lights | `block/impl/SubtleLightStorage.kt`, `SubtleLightInfo.kt` (tip) | One falloff for all, no shapes or offsets |
| Flicker of subtle lights and its values | `neo/shaders/include/fragment.glsl` and the light files (tip) | Three sine waves per vertex in place of hashed noise per pixel |
| Hiding round shadows | `mixin/EntityRenderDispatcherMixin.java` (tip) | No mixin, and only where there is a real shadow |

## Removed or deferred

| What | State |
|---|---|
| Shapes and offsets of subtle lights | Not adopted, they don't fit a grid of one texel per block |
| Subtle light on entities | Not in either version, not added |
| Tinted shadows between two translucent entities | Only the nearest one tints |

## Optimizations

- Light on water and glass reuses the draws Sodium already made for the frame (sky light), or lists that are only rebuilt with the geometry (block lights). Lights without translucent terrain around them skip the second pass.
- Points that are entirely in fog leave the block and sky light shaders before any texture or shadow map is read.
- The flicker of subtle lights is computed per vertex.
- The water rule and smooth vanilla light cost nothing per frame.

## Tests

Unit tests: `WaterTransmissionTest`, `LightLimitTest`, `SubtleLightFalloffTest`, `EntityMaterialsTest`, `SmoothedLightTest`. Client scenarios in `VibrancyQa.java`: `surfaces`, `details`, `vanilla-light`, and a second scene in `bench`.

Results on Linux with an AMD Radeon RX 9070 XT, 854x480, Mesa 26.3.2 (RADV and radeonsi):

| Scenario | Vulkan | OpenGL |
|---|---|---|
| `surfaces`, `details` | Passed, pictures looked at | Passed, pictures looked at, same as Vulkan |
| `vanilla-light` | Passed. "Leave it alone" and the mod switched off: 0 different pixels at night, before and after switching. Smooth differs by at most 16 of 255 | The same, also 0 different pixels |
| `all` (the scenarios of the port) | Passed, 14 checks | Passed, 14 checks |

The comparison in `vanilla-light` has terrain only. `master-off`, added when this was merged, also has entities: see below.

### After merging with the settings

All scenarios ran again on both backends and passed (`qa/runs/mg-*`). The new `master-off` scenario compares pictures byte for byte, at midnight and at noon, in a scene with blocks, stained glass, a cow, an iron golem and an armour stand. While the mod is off, none of these change the picture:

- the settings above, the smooth mode and the shading of entities;
- switching the mod on and off again while smooth mode is chosen;
- building the terrain without any block lights.

The reference is the mod switched off, not a game without the mod.

Frame times on Vulkan, three rounds in one session with other programs running:

| Scene | Off | Everything | Without the feature |
|---|---|---|---|
| Lights | 0.70 to 0.74 ms | 1.30 to 1.64 ms | |
| Water and animals | 0.76 to 0.82 ms | 2.00 to 2.54 ms | No light on water 1.92 to 3.18 ms, no sky light on entities 2.21 to 2.30 ms |

The port measured 0.73 and 1.18 ms for the first scene in another session, so the features probably cost a little there. The cost of a single feature is below the noise of this run. Smooth vanilla light's effect on section building was not timed.

The two log errors about the missing sprites `block/chain` and `block/copper` seen here are gone since the settings work renamed those textures.

## Known risks

| Where | Risk |
|---|---|
| Any | Only tested on Linux with an AMD Radeon RX 9070 XT |
| Improved transparency | Light goes on top of the finished picture, so it also shows on water behind clouds or rain. Depth of translucent surfaces is written, as it always is without improved transparency |
| Several translucent surfaces behind each other | Only the nearest is lit |
| Subtle lights | They can shine around a corner where two solid blocks touch only by an edge |
| Smooth vanilla light | Mixins into Sodium's three light pipelines and its light cache |
| Metal armour | The red channel is a guess at what shines. It is low on diamond |
| Other mods | One that draws translucent terrain without Sodium's vertex data gets no light on it |
