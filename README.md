![Six scenes lit by coloured block light](banner.png)

# Vibrancy: Vulkanized

Vibrancy: Vulkanized is a community fork of [Vibrancy](https://modrinth.com/mod/vibrancy), the Minecraft lighting mod by **The Typhothanian**. Vibrancy gives light-emitting blocks coloured light and real shadows while keeping the look of the game.

The fork aims to:

- run on Minecraft 26.4 with current Sodium;
- work with both of the game's graphics backends, OpenGL and Vulkan;
- offer hardware ray tracing on graphics cards that support it, with ordinary shadow maps as the fallback;
- combine upstream's unfinished v6 rewrite with features from version 4.3.8.

**This is an independent project. The original author has not reviewed or endorsed it.** Please do not report problems with this fork to him.

## Status

In development. Nothing has been released and there is no download. These parts are built, and tested on one machine only (Linux with an AMD Radeon RX 9070 XT):

- Coloured block lights with shadows, subtle lights without, and light from the sun, the moon and End flashes, on OpenGL and Vulkan.
- Light on water, glass and entities, tinted shadows, highlights and flicker.
- An optional smoother look for the game's own light. Light levels stay the same.
- Hardware ray traced shadows for block lights on Vulkan. Off by default, and still a little slower than shadow maps on the card tested. The number and distance of ray traced lights can be limited. Entities and sky light keep shadow maps.
- A config screen, and support for light files from Vibrancy 4.3.8 packs.

Windows, macOS and graphics cards from Intel and Nvidia have not been tested. [docs/CHANGES-FROM-UPSTREAM.md](docs/CHANGES-FROM-UPSTREAM.md) records everything that was done.

## Planned requirements

| | |
|---|---|
| Minecraft | 26.4, Fabric |
| Required mods | Fabric API, Fabric Language Kotlin, Sodium 0.9.4 |
| Graphics | OpenGL or Vulkan. Hardware ray tracing is optional and needs Vulkan and a card that supports it |

The mod id is `vibrancy_vulkanized`. It declares that it provides `vibrancy`, so it replaces the original and the two cannot be installed together.

## Settings

Press F7 in a world, or use [Mod Menu](https://modrinth.com/mod/modmenu) if you have it. The key can be changed in the game's controls. "Mod Enabled" switches everything off at once. Hardware ray tracing needs a restart after it is turned on.

Settings are saved in `config/vibrancy_vulkanized.json`. Block light files from Vibrancy 4.3.8 resource packs still work; its reflection textures do not.

## Compatibility

- **Iris** is not compatible, and the game will not start with both.
- **LiteLights** works, but Smooth vanilla light and Global Illumination are not available with it for now. See [docs/KNOWN-ISSUES.md](docs/KNOWN-ISSUES.md).
- **Mod Menu** is optional.

### Planned, not built

Support for Sable, Flywheel and Create. Nothing exists for them yet.

## Documentation

| If you want to | Read |
|---|---|
| Find any document | [docs/README.md](docs/README.md) |
| See what the fork changed | [docs/CHANGES-FROM-UPSTREAM.md](docs/CHANGES-FROM-UPSTREAM.md) |
| Take something back into Vibrancy or another mod | [docs/FOR-UPSTREAM.md](docs/FOR-UPSTREAM.md) |
| Bring in newer upstream work | [docs/SYNCING-WITH-UPSTREAM.md](docs/SYNCING-WITH-UPSTREAM.md) |

Upstream's [wiki](https://github.com/TheTypholorian/vibrancy/wiki) explains the original mod and its resource pack format. Check it against the version you use, because v6 changed the format.

## Credits and licence

The lighting design, the renderer this fork starts from, the block light data and the artwork above are The Typhothanian's work. [CREDITS.md](CREDITS.md) says more.

MIT, the same as the original. See [LICENSE](LICENSE).
