![Six scenes with the mod: crossing shadows of two fires, a brick hall with shining floor, a wall of stone bricks, bricks and cobblestone, skeletons around a soul campfire, a corridor and a room lit by daylight](docs/images/grid.jpg)

# Vibrancy: Vulkanized

Vibrancy: Vulkanized gives light-emitting blocks in Minecraft coloured light and real shadows, and keeps the look of the game. It runs on Minecraft 26.4, on both of the game's graphics backends, OpenGL and Vulkan.

It is a fork of [Vibrancy](https://modrinth.com/mod/vibrancy) by **The Typhothanian**. The idea, the lighting design, the renderer this fork starts from and the light data for the game's blocks are his work, and he shared all of it under the MIT licence. This fork would not exist without that. Thank you. If you like what you see here, please visit [the original](https://github.com/TheTypholorian/vibrancy). [CREDITS.md](CREDITS.md) says more.

**This is an independent project. The Typhothanian has not reviewed or endorsed it. Please do not report problems with this fork to him.** They belong in [this repository](https://github.com/THENATHE/vibrancy-vulkanized/issues).

## This is a test build

0.3.0 has the same features as 0.2.0, the first public version. Its code was rewritten from Kotlin to Java, so Fabric Language Kotlin is no longer needed. It was tested only on Linux with a Radeon RX 9070 XT, and OpenGL mostly on a software renderer. Windows, macOS and graphics cards from Nvidia and Intel have not been tested. [docs/KNOWN-ISSUES.md](docs/KNOWN-ISSUES.md) lists what is known to be wrong or missing.

## Features

On from the start:

- **Coloured block lights with shadows** from torches, lanterns, campfires and other bright blocks. Stained glass and water tint the light. Candles, glowstone, magma and similar blocks get a cheaper glow without shadows.
- **Sky light** with shadows from the sun, the moon and End flashes.
- **Entity shadows** from block lights and the sky, also for chests, signs and other block entities.
- Light on water, glass and entities, highlights on shiny blocks and metal armour, and flicker.

Off until you turn them on:

- **Hardware ray traced shadows** for block lights, on Vulkan with a graphics card that supports ray tracing. The number of ray traced lights and their distance can be limited, and rays are only used at the edges of shadows. Shadows of entities and from the sky still come from shadow maps. On the card tested this is a little slower than shadow maps alone.
- **Smooth vanilla light**: rounder pools for the game's own light. Light levels do not change.
- **Global Illumination**: light bounces off blocks, takes on their colour and reaches around corners. "On" works on both backends. "Ray Traced" adds finer shading near you and needs Vulkan and a card with ray tracing.
- **Faux PBR**: surfaces shine where you look at them from a shallow angle, by what the block is made of.
- **Raking light**: light from the side shows the relief of bricks, planks and other textures.

Block light files from Vibrancy 4.3.8 resource packs still work. The reflection textures of those packs do not.

## Before and after

The plain game is on the left, the same view with the mod on the right. The first and the fourth row use the default settings. The second has Faux PBR and raking light on, the third has raking light on, and the last two have Global Illumination set to Ray Traced.

![The same six scenes without the mod on the left and with it on the right](docs/images/before-after.jpg)

Single pairs: [two fires](docs/images/courtyard.png), [brick hall](docs/images/brick-hall.png), [walls](docs/images/walls.png), [vault](docs/images/vault.png), [corridor](docs/images/hallway.png), [daylight](docs/images/daylight-room.png).

## Requirements

| | |
|---|---|
| Minecraft | 26.4 |
| Mod loader | [Fabric](https://fabricmc.net/use/installer/) 0.20.1 or newer |
| Required mods | [Fabric API](https://modrinth.com/mod/fabric-api), [Sodium](https://modrinth.com/mod/sodium) 0.9.4 or newer |
| Optional | [Mod Menu](https://modrinth.com/mod/modmenu), as another way to open the settings |
| Graphics | OpenGL or Vulkan. Ray tracing needs Vulkan and a card that supports it |

The mod is only needed on the client.

## Installing

1. Install Fabric for Minecraft 26.4.
2. Download the jar from the [releases page](https://github.com/THENATHE/vibrancy-vulkanized/releases). If there is a file with `sources` in its name, it is not needed.
3. Put it in the `mods` folder, together with Fabric API and Sodium.
4. Remove the original Vibrancy if you have it. This fork replaces it, and the two cannot be installed together.

## Settings

Press F7 in a world, or use Mod Menu. The key can be changed in the game's controls. "Mod Enabled" switches everything off at once. If the game was started without ray tracing, it needs a restart after you turn on ray traced shadows or Ray Traced global illumination.

Settings are saved in `config/vibrancy_vulkanized.json`.

## Compatibility

- **Lithium, FerriteCore and ScalableLux** were tested together with the mod.
- **LiteLights** works, but Smooth vanilla light and Global Illumination are not available with it for now. See [docs/KNOWN-ISSUES.md](docs/KNOWN-ISSUES.md).
- **Iris** is not compatible. The game will not start with both.

## Documentation

| If you want to | Read |
|---|---|
| See what is known to be wrong | [docs/KNOWN-ISSUES.md](docs/KNOWN-ISSUES.md) |
| See what is new in each version | [CHANGELOG.md](CHANGELOG.md) |
| Find any document | [docs/README.md](docs/README.md) |
| See what the fork changed | [docs/CHANGES-FROM-UPSTREAM.md](docs/CHANGES-FROM-UPSTREAM.md) |
| Take something back into Vibrancy or another mod | [docs/FOR-UPSTREAM.md](docs/FOR-UPSTREAM.md) |
| Bring in newer upstream work | [docs/SYNCING-WITH-UPSTREAM.md](docs/SYNCING-WITH-UPSTREAM.md) |

Upstream's [wiki](https://github.com/TheTypholorian/vibrancy/wiki) explains the original mod and its resource pack format. Check it against the version you use, because the format changed after 4.3.8.

## Licence

MIT, the same as the original. See [LICENSE](LICENSE). Copyright (c) 2026 The Typhothanian for Vibrancy and THENATHE for the changes made in this fork.
