# Known issues

What is known to be wrong or missing in 0.3.0+26.4. The rewrite in Java changed nothing here, 0.2.0 has the same issues. Faults that were fixed are in the records under `changes/`.

## Together with LiteLights

- **Smooth vanilla light and Global Illumination are not available.** LiteLights draws terrain with a shader of its own, for its shadows, fog, snow and water. These two effects change Sodium's shader and would replace it, so with either of them on, LiteLights' shadows on terrain were gone and its water looked like the game's. They are now off as long as another mod's shader is in use. The log says so once, and the config screen shows both as unavailable, with the reason. Choices made before are kept.
  - The mod only learns about the other shader once terrain was drawn. In the config screen opened from the title screen, both can still be chosen.
- **Sky light comes on top of LiteLights' sunlight.** Ground in the morning sun gets about 20 of 255 brighter, the same as without LiteLights. Both mods work out sun shadows of their own. No doubled shadow edges and no doubled fog were seen in pictures of the morning, the evening and midnight. If it is too bright, turn sky light off in this mod.

What it takes to have both effects with LiteLights:

1. Patch the source of the shader that the pipeline really has, rather than Sodium's. The places the patch looks for are not in LiteLights' shader: it hands the light coordinates to the fragment shader and looks the light up there, after its shadows.
2. A small hook in LiteLights would be more robust: one function for the light at a point that another mod can replace, and a varying for the position the light volume needs.
3. The pipeline's defines, layouts and bindings have to stay, and both mods' lists of pipelines have to be renewed when LiteLights turns its shader on or off.

## Everywhere

- Ray traced global illumination can take long to settle, see the end of [changes/performance-sweep.md](changes/performance-sweep.md).
- Turning Global Illumination off while Smooth vanilla light stays on can leave the smooth light very slightly different for a moment (3 of 255 in one of several test runs). Not reproduced on demand.
- With the validation layer on and improved transparency in use, the game stops in a render pass of its own. This only concerns development.
- `uk_ua.json` has 13 of 111 texts. The rest are shown in English.
- Only tried on Linux, with Vulkan on a Radeon RX 9070 XT with Mesa. OpenGL was mostly run on a software renderer and only a little on that card.
