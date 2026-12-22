# Boundaries of `ambient`, `surface` and `compat`

What has to be changed once the other packages are Java as well. These three have no Kotlin left.

## Calls into Kotlin

| Where | Written now | Once the other side is Java |
|---|---|---|
| `AmbientLight.currentSun`, `SurfaceShading.writeUniforms` | `SkyLight.INSTANCE.isRendered()`, `.getLightDirection()`, `.getLightColor()` | Static |
| `AmbientLight.sectionChanged`, `AmbientTerrain.replace`, `TracedIllumination.update` | `RayTracing.INSTANCE.sectionChanged`, `.fail` | Static |
| `TracedIllumination.update` | `RayTracing.INSTANCE.getIlluminationScene$com_thenathe_vibrancy_vulkanized()`, the name Kotlin gives an `internal` getter | `RayTracing.getIlluminationScene()` |
| `TracedIllumination.update` | `scene.updateSurfaces(…, isVisible::test, (tracer, isChanging) -> { …; return Unit.INSTANCE; })` | `isVisible` itself, as it is a `LongPredicate`, and no return. Then remove `import kotlin.Unit` |
| `TracedIllumination` | `HardwareRayTracing.INSTANCE.unavailableReason()` | Static |
| `EntityIllumination.update`, `.render` | `EntityGeometry.INSTANCE.getEntries()`, `.getBatches()`, `.bindVertices`, `LightPipelines.INSTANCE.use`, `.entityIllumination`, `QuadDraws.INSTANCE.draw`, `PushConstants.INSTANCE.begin()` | Static. `use` and `bindVertices` together are `EntityGeometry.usePipeline` in the Java version |
| `EntityIllumination` | `entity.getHasDraws()`, `batch.getHasLightLevel()`, `batch.getSize()`, `batch.key.isTranslucent`, `batch.key.format` | `hasDraws()`, `hasLightLevel()`, `size()`, `isTranslucent()`, `format()` |

These compile as they are for as long as the other side keeps them: public fields of `VibrancySettings`, `LightFrame.camera`, `EntityGeometry.Entry` and `Info` of both kinds of block lights (`color`, `radius`, `offset`, which need `()` if it becomes a record), `BlockLightType.Raytraced.registry` and `BlockLightType.Subtle.registry`, `Vibrancy.id`, `Vibrancy.materialAtlasId`, `SurfaceTracer.MAX_ENTITIES`, `RayTracing.getNeedsRestart()`, `RayTracing.getFailure()`, and the getters of `TracedScene`. `TracedScene`, `SurfaceTracer` and `LightSources` have to be public.

## Changed outside of the packages

Kotlin doesn't see static getters as properties, and the former objects have no `INSTANCE` any more.

| File | Change |
|---|---|
| `Vibrancy.kt` | `EntityIllumination.isActive()`. `SurfaceFiles()` for the reload listener, `new SurfaceFiles()` in Java |
| `SkyLight.kt` | `SurfaceShading.hasSkySheen()` |
| `rt/RayTracing.kt` | `AmbientTerrain.isUnavailable()` |
| `AmbientQa`, `ReadmeQa`, `TimingQa` and `VibrancyQa` in `src/clientqa` | `AmbientLight` without `INSTANCE` |

## What callers find in place of the Kotlin versions

All former objects are classes with static members, so other branches that still write `SurfaceShading.INSTANCE`, `AmbientTerrain.INSTANCE` and the like only have to drop the `INSTANCE`.

- `VoxelSun` is a record: `x()` and `red()`, not `getX()` and `getRed()`.
- `Offenders.guard` takes a `Runnable`. It was an inline function, so its action cost nothing. `EntityGeometry.kt` calls it for every model in every frame and allocates a small object for each until it is replaced by the Java version, which uses `contains` and `onFailure` with a `try` of its own. Both are public for that.
- `VibrancyOptions` can keep `TerrainShader::unavailableReason`, `TracedIllumination::notice` and `TracedIllumination::isUnavailable`.
- Everything that only these packages use is visible to nobody else now.
