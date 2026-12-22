# Credits

## The Typhothanian, author of Vibrancy

This fork exists because The Typhothanian built Vibrancy and chose to share it under the MIT licence. Thank you.

The hard part of this mod is his. In particular:

- the idea, and the restraint behind it: coloured light and true shadows that still look like Minecraft;
- the shadow-mapped block light renderer in v6, which draws from Sodium's own terrain buffers instead of building a second copy of the world;
- the software ray tracer of the 4.x versions, which traces shadows to the texel in a fragment shader;
- subtle lights, entity shadows, tinted light through coloured blocks, specular reflections, and sun and moon shadows;
- the light data for the game's blocks, and hundreds of hand-prepared material, reflection and transmission textures;
- the artwork he made for Vibrancy: `banner.png`, `banner_with_title.png`, `title.png` and `icon_downscaled.png` in this repository, and the pictures in `resource_packs/glowing_ores`;
- Big Shot Lib, the rendering library behind the 4.x versions, whose fog handling is a reference for this fork.

His public repository, with its full history and experimental branches, made it possible to understand not only how things work but why they changed.

- Source: https://github.com/TheTypholorian/vibrancy
- Modrinth: https://modrinth.com/mod/vibrancy
- Big Shot Lib: https://github.com/TheTypholorian/big_shot_lib

If you enjoy this fork, please visit the original.

Vibrancy is Copyright (c) 2026 The Typhothanian, MIT licence. The full text is in [LICENSE](LICENSE) and must stay with every copy. The upstream history also contains commits by "Starman"; thank you too.

The original author is not involved in this fork and has not endorsed it. Its faults are ours.

## Fork

Vibrancy: Vulkanized is maintained by THENATHE. Fork changes are also under the MIT licence.

The fork has its own icon, `src/main/resources/icon.png`, drawn by `qa/make_icon.py`. The pictures in `docs/images` were taken with the fork in its own test scenes. Both are under the MIT licence as well. The game in the pictures, with its textures, is Mojang's.

## Projects the mod depends on

| Project | By | Used for |
|---|---|---|
| [Sodium](https://github.com/CaffeineMC/sodium) | CaffeineMC and contributors | Terrain rendering. The mod reads Sodium's meshes and could not work this way without it |
| [Fabric Loader and Fabric API](https://fabricmc.net) | FabricMC | Mod loading, rendering events, resource loading |
| [Mixin](https://github.com/SpongePowered/Mixin) and [MixinExtras](https://github.com/LlamaLad7/MixinExtras) | SpongePowered; LlamaLad7 | Changes to game code |

## Optional integration

[Mod Menu](https://github.com/TerraformersMC/ModMenu) by TerraformersMC can open the config screen. The mod works without it.

The options in that screen, and much of their wording, follow The Typhothanian's config for Vibrancy 4.3.8.

## Build and development tools

These appear in the v6 build files: Gradle, Kotlin and KSP, Fabric Loom, [Stonecutter](https://stonecutter.kikugie.dev) and Fletching Table by KikuGie, ModStitch by isXander, Mod Publish Plugin by modmuss50, the dotenv Gradle plugin by klahap, and [spark](https://spark.lucko.me) by lucko for profiling.

Upstream's code is written in Kotlin. Since 0.3.0 this fork is written in Java, see [docs/changes/java-rewrite.md](docs/changes/java-rewrite.md). Versions up to 0.2.0 needed [Fabric Language Kotlin](https://github.com/FabricMC/fabric-language-kotlin) by FabricMC.

## Referenced by 4.3.8

These are not dependencies of v6. Versions 4.x worked with them, and the fork may again: YetAnotherConfigLib by isXander, Sable by ryanhcode, Create and Flywheel.

Each project has its own licence. Update this page when a dependency is added or removed.
