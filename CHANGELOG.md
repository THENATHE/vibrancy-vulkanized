# Changelog

## 0.3.1+26.4

- Fixed a crash when a world was entered with Faux PBR or raking light already turned on. 0.2.0 and 0.3.0 both had it.

## 0.3.0+26.4

The code was rewritten from Kotlin to Java. There are no new features, and nothing about the light, the settings or resource packs changed.

- Fabric Language Kotlin is no longer needed. If no other mod of yours uses it, you can remove it.
- Your settings carry over, there is nothing to do.

How the two versions were compared is in [docs/changes/java-rewrite.md](docs/changes/java-rewrite.md). The [known issues](docs/KNOWN-ISSUES.md) are the same as before. This is still a test build, tried only on Linux with a Radeon RX 9070 XT.

## 0.2.0+26.4

The first public version, and a test build. It was tested only on Linux with a Radeon RX 9070 XT.

It is a fork of [Vibrancy](https://github.com/TheTypholorian/vibrancy) by The Typhothanian, based on his unfinished v6 rewrite. Compared with that:

- Runs on Minecraft 26.4 with Sodium 0.9.4, on OpenGL and Vulkan.
- Light on water, glass and entities, highlights, flicker, a limit for the number of lights, and sky light on entities.
- Hardware ray traced shadows for block lights on Vulkan. Off by default.
- Smooth vanilla light and Global Illumination, which can also be ray traced. Off by default.
- Faux PBR and raking light on terrain. Off by default.
- A settings screen on F7, and support for block light files from Vibrancy 4.3.8 packs.

What is known to be wrong is in [docs/KNOWN-ISSUES.md](docs/KNOWN-ISSUES.md). Every change is recorded in [docs/CHANGES-FROM-UPSTREAM.md](docs/CHANGES-FROM-UPSTREAM.md).
