# Faux PBR and raking light

This record covers two optional effects on terrain. Faux PBR makes surfaces shine where they are looked at from a shallow angle. Raking light shows the relief of a texture where light comes from the side. Both are off by default, need no special resource pack, and work on OpenGL and Vulkan with ray tracing on or off.

- Fork base: `c609af55`
- Kotlin files without a folder are in `src/main/kotlin/com/thenathe/vibrancyvulkanized/surface/`, shaders in `src/main/resources/assets/vibrancy/shaders/`.

Written before 0.3.0, when the mod was in Kotlin. The class of a `.kt` file named here is in `src/main/java` now, in the same package. See [java-rewrite.md](java-rewrite.md).

## Added

| What | Where | How it works |
|---|---|---|
| How rough and how bumpy each block is | `SurfaceMaterial.kt` | A table by the block's sounds, which say what it is made of, and a few words of its name |
| Files that correct it | `SurfaceFiles.kt`, `assets/minecraft/rtx/surface/` | See "For resource packs" |
| Relief and roughness of every texel | `SurfaceTexels.kt`, `SurfaceAtlas.kt` | A second texture with the layout of the block atlas, worked out once from the textures in use |
| Both effects | `SurfaceShading.kt`, `include/surface_shading.glsl` | Variants of the shaders that already draw block and sky light on terrain |
| Test scenes | `ShadingQa.java`: `shading`, `shading-terrain`, `shading-bench` | |

### Settings

| Field in `VibrancySettings` | Id in the config file | Type | Default | Range |
|---|---|---|---|---|
| `fauxPbrEnabled` | `fauxPbr.enabled` | Boolean | `false` | |
| `fauxPbrStrength` | `fauxPbr.strength` | Float | `1` | 0.25 to 2 |
| `rakingLightEnabled` | `rakingLight.enabled` | Boolean | `false` | |
| `rakingLightStrength` | `rakingLight.strength` | Float | `1` | 0.25 to 2 |

They are on the General page and apply at once. Terrain is not built again.

### The surface texture

Sodium's vertices don't say which block they belong to, but the texture coordinate says which sprite. So everything known about a surface is kept per sprite, four bytes per texel: the slope along u and v, the roughness and the height.

- Bright texels are high and dark ones low, relative to the average of the sprite. Slopes wrap around at the edge of the sprite, so nothing is read from a neighbour in the atlas.
- The roughness is the block's, a little lower on bright texels, and lower again where the existing `rtx/material` texture is red.
- Smaller mip levels are averages. Slopes cancel out in them, so relief fades with distance before it could shimmer.
- Animated textures use the average of all frames.
- Where several blocks share a sprite, the one it is named after counts, or else the first.

### Faux PBR

Whether a surface is rough depends on the angle. By Rayleigh's criterion, bumps stop mattering once light from their top and bottom arrives nearly together, and that difference shrinks with the cosine of the angle. The shader turns this into `smoothness = exp(-(5 * roughness * cosine)^2)` and uses it three times: highlights get tighter, the texture's bumps disturb them less, and the sky's reflection comes in. Fresnel's law, in Schlick's approximation, then makes everything stronger at shallow angles.

| Term | Drawn in | Notes |
|---|---|---|
| Highlight of a block light | Block light pass | GGX, coloured by the light and half by the block. In shadow where the light is |
| Highlight of the sun or moon | Sky light pass | The same, with the sky light's shadows |
| Sheen in the colour of the sky | Sky light pass, or a pass of its own when there is no light from the sky | Horizon to sky colour by the reflected direction, with the glow of sunrise and sunset. Weaker under a roof, none underwater or in other dimensions |

Rough blocks such as dirt and wool get a tenth of the highlight at most.

### Raking light

For every texel, the shader compares the slope with the direction of the light. The shallower the light, the more it catches on slopes that face it and on high texels, and the more it leaves out the rest. Light that comes straight at a face changes nothing.

Adding less light was not enough to see it, as the game's own light is already there and comes from everywhere. So the light passes also multiply what is on screen: the shader's alpha is a factor for the colour below it. Hollows that a light rakes across get darker than the game drew them, as far as the light reaches and only where it isn't in shadow.

### For resource packs

`assets/<namespace>/rtx/surface/<block>.json`, with both entries optional:

```json
{
  "roughness": 0.3,
  "relief": -1
}
```

`roughness` goes from 0 to 1. `relief` goes from -2 to 2: 0 is flat, and below 0 the dark parts stick out. The mod uses it for bricks, whose mortar is brighter than the bricks. Fluids use `water.json` and `lava.json`.

### Alternatives that were rejected

| Alternative | Why not |
|---|---|
| Patching Sodium's terrain shaders, as smooth light does | The light passes already know the direction, colour and shadow of each light |
| Slopes from the block atlas in the shader | Four more texture reads per light, and neighbours at sprite edges are other blocks |
| Screen space reflections | Break at the edge of the screen, and need a copy of the picture |

## Changed

| What | Before | Now |
|---|---|---|
| `include/block_light_surface.glsl`, `sky_light/render.fsh` | | Additions between `#ifdef`s. With both effects off, what is left is the same code token for token |
| `LightPipelines.kt` | | Terrain pipelines have variants for both effects |
| `net/typho/vibrancy/SkyLight.kt` | Drew nothing without light from the sky | Draws the sheen if Faux PBR is on |
| `net/typho/vibrancy/Vibrancy.kt` | | Prepares and closes `SurfaceShading`, one more reload listener |
| `BlockLightRenderer.kt` | A rejected ray tracing pipeline turned ray tracing off | Not if it was a variant for these effects. Those are turned off first |

## Adopted

None. No code comes from Sodium, a shader pack or another mod.

## Removed or deferred

| What | State |
|---|---|
| Subtle lights | No highlights or relief. They are cheap on purpose |
| Entities and block entities | Unchanged. Their textures have no surface data |
| Relief on water, ice and glass | Only highlights and sheen |

## Optimizations

- With both off there is no texture, no buffer, no draw and no shader code for them.
- One texture read per light and pixel, plus one uniform buffer. No additional draws while there is light from the sky.

### Cost

Time the graphics card takes for the game's main pass, which all lights are drawn in. Radeon RX 9070 XT, 1920x1080, `shading-bench`, average of three rounds in one session. Rounds differ by less than 0.02 ms.

| Scene | Both off | Faux PBR | Raking light | Both |
|---|---|---|---|---|
| Floor with 27 torches, Vulkan | 1.46 ms | 2.28 ms | 1.99 ms | 2.57 ms |
| The same, OpenGL | 1.48 ms | 2.32 ms | 2.04 ms | 2.59 ms |
| Lake by day, Vulkan | 0.17 ms | 0.25 ms | 0.18 ms | 0.26 ms |
| The same, OpenGL | 0.18 ms | 0.27 ms | 0.20 ms | 0.28 ms |
| Rocks in the morning, Vulkan | 0.09 ms | 0.13 ms | 0.10 ms | 0.14 ms |
| The same, OpenGL | 0.10 ms | 0.15 ms | 0.11 ms | 0.15 ms |

The cost grows with the number of lights that overlap on screen. Frame times were held at 120 frames per second in these runs and show nothing. The cost with ray tracing on was not measured.

Switching either on works out the surface texture, which takes a moment on the render thread: 80 to 350 ms with the game's own textures. It is kept until both are off or resources are reloaded. It takes as much graphics memory as the block atlas.

## Tested

- `shading` on Vulkan, on OpenGL and on Vulkan with ray tracing. Switching an effect off again leaves the same picture, except for water, which moves and wasn't compared.
- `shading-terrain` on Vulkan.
- `master-off` on both, and `ambient-default` against a build of the fork base. On Vulkan all four pictures are identical byte for byte. On OpenGL two are. The other two differ by at most 2 of 255, but so do two runs of the fork base (up to 3), so OpenGL can't show more than that. The shader code is the same there too.
- The pages of the config screen.

Not tested: other graphics cards, high resolution or old light packs together with these effects, shimmer while moving, the Nether and the End.

## Known risks

- The relief is a guess. Painted dark details, such as knots in planks, look like dents.
- Every light that rakes across a hollow darkens it, so many lights close together make for deeper relief.
- Highlights and relief from the sun and moon need Sky Light to be on. The sheen doesn't.
- Reflections never show the world.
- The first moment after switching an effect on takes longer with high resolution packs.
- `sky_light/render.fsh` and `include/block_light_surface.glsl` have to stay the same with both effects off. Rewording an expression there can change colours by one step.
