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

