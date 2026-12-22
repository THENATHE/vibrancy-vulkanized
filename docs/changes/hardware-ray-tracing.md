# Hardware ray tracing: what is new

Status: prototype in `rt-spike/`, not part of the mod yet. Design, measurements and gaps are in [RT-DESIGN.md](../RT-DESIGN.md).

Nothing in upstream Vibrancy's source was changed. The code is new, except that the tint rule for light through translucent blocks follows the behaviour of Vibrancy 4.3.8 by The Typhothanian. The prototype is MIT, like upstream.

## Added

- Optional Vulkan feature set for ray queries, enabled only where the device supports all of it, with a readable reason when it is not available.
- Bottom-level acceleration structures for terrain sections within reach of a light, built in the background from the game's own section compiler, then compacted.
- Top-level structure over those sections, rebuilt only when lights, blocks or the origin change.
- Additive light pass between solid and translucent terrain, with one shadow ray per pixel and light.
- Shadows through cutout textures such as leaves and iron bars.
- Coloured light through stained glass and other translucent blocks.
- Surface normal and texture found by a short ray, without a G-buffer.
- Separate Vulkan memory allocator with buffer address support.
- Test driver and launch scripts, with validation layer options.

## Behaviour without support

On OpenGL, or where an extension is missing, nothing is created and the reason is logged once. The prototype draws no lights in that case. The shadow map fallback belongs to the real mod.

## Not included

- Shadows from entities and block entities.
- The settings screen, and the switch between this path and shadow maps.

## Dependencies

Sodium is optional. No Sodium code is copied or patched.
