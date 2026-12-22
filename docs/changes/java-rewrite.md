# Java instead of Kotlin

Upstream v6 is written in Kotlin, and so was this fork up to 0.2.0. For 0.3.0 all of it was rewritten in Java. The aim was a mod that behaves exactly the same and doesn't need Fabric Language Kotlin. No feature was added, removed or changed. Shaders, textures, light data and translations are the same files.

- Fork base: `dcaa5728`, the last commit with Kotlin. The published 0.2.0+26.4 is what the Java version was compared with
- State: complete. There is no Kotlin left in the mod, its tests or its dependencies. The build script is still Gradle's Kotlin DSL, which isn't part of the mod

## What was done

85 Kotlin files of the mod and 31 of its tests became Java. Four parts were converted separately and then merged: the renderer, ambient light with surface shading, ray tracing, and the core with settings and resources. The mixins were Java already. Only their calls into the rest changed, and `AtlasManagerMixin` no longer uses Kotlin's collections.

| Before | Now |
|---|---|
| `src/main/kotlin/` and `src/test/kotlin/` | `src/main/java/` and `src/test/java/`, same packages |
| Entry points through the `kotlin` adapter | Plain class names in `fabric.mod.json` |
| `fabric-language-kotlin` in `depends` | Gone |
| Kotlin plugin and library in `build.gradle.kts` | Gone |
| `qa/run_client.py` installs Fabric Language Kotlin | It doesn't, and `--kotlin-jar` is gone |

## Where to find a class

A class has the same name and package as before. Kotlin allowed several in one file, and those have files of their own now:

| Kotlin file | Java files |
|---|---|
| `ambient/Voxels.kt` | `VoxelLight`, `VoxelKind`, `VoxelKinds`, `VoxelSection`, `Face` |
| `ambient/AmbientSolver.kt` | `AmbientSolver`, `AmbientOptions`, `AmbientResult`, `AmbientTile` |
| `ambient/BounceLight.kt` | `BounceLight`, `VoxelSun`, `LitSurfaces`, `PlacedLight` |
| `ambient/SectionSnapshot.kt` | `SectionSnapshot`, `BlockKindReader` |
| `config/Setting.kt` | `Setting`, `BooleanSetting`, `NumberSetting`, `IntSetting`, `FactorSetting`, `ChoiceSetting`, `SettingCategory`, `SettingReload` |
| `config/SettingsStore.kt` | `SettingsStore`, `SettingsDraft` |
| `VibrancySettings.kt` | `VibrancySettings`, `VanillaLightMode`, `GlobalIllumination`, `EntityShadowMethod` |
| `render/DrawList.kt` | `DrawList`, `QuadIndices` |
| `rt/SurfaceTracer.kt` | `SurfaceTracer`, `TracedLamp` |
| `rt/TracedSurfaces.kt` | `TracedSurfaces`, `LightSources` |

Decisions about names:

- **Kotlin objects** are classes with static members and a private constructor, without `INSTANCE`. The exceptions are handed to the game as objects: `BlockLightInfoLoader`, `SkyLightInfoLoader`, `EntityMaterials`, `VibrancyDebugInfo`, `BlockLightType.Raytraced` and `BlockLightType.Subtle`.
- **Properties** became `getX()`, or `isX()`, `hasX()` and `wantsX()` for questions. Settings in `VibrancySettings` and values read many times per frame stay plain fields.
- **Data classes** became records, so `info.radius()` and not `info.getRadius()`.
- **Extension functions** became static methods of the class that had them: `Vibrancy.isVisible(section, viewport)`, `JsonInheritance.mergeInto(json, other)`, `VisibleTerrain.draw(...)`.
- **Inline functions with lambdas** cost nothing in Kotlin, but an ordinary Java method would need an object for each call. Where they ran for every light or model of every frame, the callers have the loop themselves: `EntityGeometry.drawBatches`, `EntityBatch.collect`, `SubtleLightFalloff.forEachBlock` and `Offenders.guard` in `EntityGeometry`. `BounceLight.follow` became the small class `Ray`.
- `internal` doesn't exist in Java. `LightSources`, `RayBudget`, `SurfaceTracer` and `TracedScene` are public because other packages use them.
- `RayTracingQa` finds the fields `scene`, `terrain`, `mesher` and `worker` by their names.
- Unit tests have short method names. The sentences they were called before are in `@DisplayName`.

## Everything the mod registers

Compared between both versions by a script over the sources, and by the harness described below for the settings. All rows are equal in number, names and order.

| What | Count | Which |
|---|---|---|
| Settings | 38 | See the next table |
| Texts in `en_us.json` | 112 | The file is unchanged. Every key the code asks for is the same as before |
| Keys | 2 | `key.vibrancy.config` (F7), `key.vibrancy.debug.reload_selected_light` (F8), with the category `vibrancy:keys` for the first and the game's debug keys for the second |
| Reload listeners | 5 | `vibrancy:block_lights`, `sky_lights`, `entity_materials`, `surfaces`, `retry_shaders` (after the game's shaders) |
| Events | 13 | `LevelRenderEvents`: `END_EXTRACTION`, `BEFORE_RENDER_PASS`, `AFTER_OPAQUE_TERRAIN`, `AFTER_SOLID_FEATURES`, `AFTER_TRANSLUCENT_FEATURES`, `AFTER_TRANSLUCENT_TERRAIN`, `AFTER_RENDER_PASS`. `ClientTickEvents.END_CLIENT_TICK` twice, `ClientLifecycleEvents.CLIENT_STARTED` and `CLIENT_STOPPING`, `CommonLifecycleEvents.TAGS_LOADED`, `ClientChunkEvents.CHUNK_LOAD` |
| Debug screen entry | 1 | `vibrancy:info` |
| Mixins | 31 | 21 in `vibrancy.mixins.json`, 6 in `vibrancy_ambient.mixins.json`, 4 in `vibrancy_rt.mixins.json`, with 62 injectors and accessors |
| Shader pipelines | 9 kinds with variants | `vibrancy:raytraced_light/render`, `raytraced_light/shadow_map`, `subtle_light/render`, `sky_light/render`, `sky_light/shadow_map`, `entity_illumination/render`, `surface_depth/render`, `traced_surfaces/*` (light, bounce, entity, gather, filter), and Sodium's terrain pipelines with a suffix for smooth and bounced light. Same names and defines |
| System properties | 2 | `vibrancy.rt.disable`, `vibrancy.rt.simulateMissing` |
| Files | 1 | `config/vibrancy_vulkanized.json` |

The settings, by section of the config file:

| Section | Settings |
|---|---|
| `general` | `modEnabled`, `translucentLight`, `flickerStrength` |
| `appearance` | `vanillaLight`, `removeFaceShading`, `hideEndFlash` |
| `globalIllumination` | `mode`, `strength` |
| `fauxPbr` | `enabled`, `strength` |
| `rakingLight` | `enabled`, `strength` |
| `blockLights.raytraced` | `enabled`, `brightness`, `maxRendered`, `updatesPerFrame`, `animatedUpdatesPerFrame` |
| `blockLights.subtle` | `enabled`, `brightness` |
| `specularReflections` | `enabled`, `strength`, `exponent` |
| `skyLights` | `enabled`, `brightness`, `resolution`, `translucentEnabled`, `onEntities`, `entityShadowDistance` |
| `entityShadows` | `enabled`, `blockEntityShadows`, `hideVanillaShadows`, `distance`, `maxLights` |
| `rayTracing` | `enabled`, `maxLights`, `distance`, `onlyShadowEdges`, `entityShadowMethod` |

## Differences

None of these was seen in the game. They were found by reading, and concern values that don't occur or errors inside of the mod.

| Where | Kotlin | Java |
|---|---|---|
| Rounding something that isn't a number (`roundToInt`, `Math.round`) | Throws | 0 |
| Limiting -0.0 to a range that starts at 0 (`coerceIn`, `Math.clamp`) | -0.0 | 0.0 |
| Looking up the graphics memory address of a light that has none, a fault in the mod if it happens | `NoSuchElementException` | `NullPointerException` |
| Class names in stack traces and crash reports | `BounceLightKt`, `VisibleTerrainKt` and lambda classes of Kotlin | Java's |

## How the versions were compared

Always 0.3.0 against the published jar of 0.2.0+26.4, on a Radeon RX 9070 XT with Mesa 26.3.2 on Linux.

- **Unit tests**: the same 132, all pass. Each Java test was compared with its Kotlin version, and checks at least as much.
- **Settings**: 38 settings and 9 config files, among them broken ones, values out of range and unknown keys, read, changed and written by both versions. 4,227 lines of output, identical.
- **Light data**: everything the loaders make of the files in the jar, in a 4.3.8 pack and in files with mistakes. 4,766 lines and 23 messages in the log, identical.
- **Light in the air**: 2,221 results of the solver for made-up terrain, the curves of the atlas, and the relief and materials of textures. Identical to the last bit.
- **In the game**: the scenarios below. No line in the logs mentions Kotlin.

| Scenario | Options | Checks passed |
|---|---|---|
| `master-off` | Vulkan, OpenGL | 32 of 32 on each |
| `all` | Vulkan, OpenGL | 22 of 22 on each |
| `all` | Vulkan with Lithium 0.27.1, FerriteCore 9.0.0 and ScalableLux 0.3.0-alpha.0.10 | 22 of 22 |
| `settings` | OpenGL, `--pack qa/legacy_pack --pack resource_packs/glowing_ores` | 14 of 14 |
| `shading` | | 25 of 25 |
| `ambient` | | 21 of 21 |
| `ambient-traced` | `globalIllumination.mode="ray_traced"`, without and with the validation layer | 33 of 33 on each, no messages |
| `rt` | `rayTracing.enabled=true`, with the validation layer | 41 of 41, no messages |
| `rt-rejected` | `rayTracing.enabled=true`, `--pack qa/broken_entity_rays` | 8 of 8 |
| `lifetime` | | 11 of 11 |
| `mobs` | | 2 of 2 |
| `crowd` | | 6 of 6 |
| `offenders` | | 6 of 6 |
| `beside` | LiteLights 1.3.8 | 6 of 6 |
| `readme` | 1920 x 1080, `globalIllumination.mode="ray_traced"` | 20 of 20 |

### Pictures

Two runs of the same version are rarely equal to the last pixel: flames, particles and water move, and lights flicker with the time. So every Java picture was compared with two of Kotlin, and those with each other. "Differs" is the number of pixels with any difference, and the largest one of 255.

| Scenario | Java and Kotlin | Kotlin and Kotlin |
|---|---|---|
| `master-off`, OpenGL | 28 of 28 pictures identical to one of the two runs | At most 12, 69,702 pixels |
| `master-off`, Vulkan | About 600 pixels in a torch flame and an armour stand | The same places, about 600 |
| `mobs` | At most 2 | One run only |
| `ambient` | At most 5 without water in view | At most 5 |
| `ambient-traced` | At most 2 against one run, 30 of 47 identical | At most 13 |
| `shading` | At most 3 against one run, with the pictures of water identical | At most 13 without water in view |
| `readme` | At most 2 without a flame in view, 7 of 12 identical | At most 1 without a flame in view, 7 of 12 identical |
| `all`, config screen | Identical to one Kotlin run on each backend, for OpenGL one from before 0.2.0 | At most 12, from the world behind it and a "Saving world" text |

In the scenes of `all` and `beside` with flames, water, rain or clouds, no two runs of either version agree, and Java is no farther from Kotlin than Kotlin from itself.

### Speed

`timing` with ray tracing available, 1920 x 1080, nothing else of the tests running, in the order Kotlin, Java, Kotlin, Java. Averages over all settings with the mod on, both runs of a version together, in milliseconds per frame. The graphics card's time includes what the mod does before the main pass.

| Scene | | Kotlin | Java |
|---|---|---|---|
| A few lights | Mod's processor time | 0.056 | 0.055 |
| | Graphics card | 0.439 | 0.439 |
| | Memory taken by the mod | 6.9 KB | 6.3 KB |
| 81 lights | Mod's processor time | 0.257 | 0.255 |
| | Graphics card | 1.53 | 1.55 |
| | Memory taken by the mod | 29.4 KB | 26.3 KB |
| Entities by day | Mod's processor time | 0.700 | 0.693 |
| | Graphics card | 1.07 | 1.07 |
| | Memory taken by the mod | 148 KB | 146 KB |
| Generated terrain | Mod's processor time | 0.528 | 0.527 |
| | Graphics card | 1.09 | 1.16 |
| | Memory taken by the mod | 108 KB | 106 KB |

The larger number for the graphics card in generated terrain comes from two places. One Java run was disturbed while its first scenes were measured, with the mod off as well (0.33 instead of 0.17). And two settings were still changing when they were measured, which differs from run to run. Without those, Kotlin takes 0.76 and Java 0.77 on average, and both 1.23 with ray traced shadows.

The background work for Global Illumination takes 1 to 2% longer in Java, measured outside of the game with the same made-up terrain six times for each (27.8 and 28.4 seconds, runs of one version differ by up to 1 second). Writing `BounceLight.Ray` out as local variables gained too little to be told from chance, so it stayed a class.

The jar is smaller, 1.01 MB instead of 1.29 MB, with 218 classes instead of 330.
