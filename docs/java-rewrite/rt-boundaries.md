# Boundaries of the `rt` package

What the integration step has to look at once the other packages are Java too. Everything in `com.thenathe.vibrancyvulkanized.rt` is Java now.

## Calls from `rt` into Kotlin

| Place in `rt/` | Written for Kotlin |
|---|---|
| `RayBudget.share` | `LightLimit.INSTANCE.approach` |
| `SectionSelection.reached` | `CubeShadowProjection.INSTANCE.isInRadius` |
| `RayTracing.provider` | `AmbientTerrain.INSTANCE.isUnavailable()` |
| `SurfaceTracer.draw` | `LightPipelines.INSTANCE.use`, `PushConstants.INSTANCE.begin()` |
| `SurfaceTracer.draw`, `TracedSurfaces.isSlowChange`, `TracedSurfaces.isInSunPath`, `TracedSurfacesTest` | `VoxelSun` getters and constructor. As a record it has `x()` and not `getX()` |
| `RayQueryProvider` | Implements `LightShadowProvider` with `getShaderDefine`, `getFragmentShader`, `getBindGroupLayout` and `getHasShadowData`. `update` takes `List<? extends RaytracedLight>`, which is how Java sees Kotlin's `List<RaytracedLight>` |
| `RayTracing`, `TracedScene`, `TracedTerrain` | `List<? extends RaytracedLight>` for the same reason. Can stay, or become `List<RaytracedLight>` together with the interface |

These compile as they are for as long as the other side keeps public fields: `VibrancySettings.*`, `Vibrancy.id`, `Vibrancy.transmissionAtlasLocation`, `PushConstants.VEC4`, `BlockLightType.Raytraced.registry` and `BlockLightType.Subtle.registry`, the fields of both `Info` classes (`color`, `radius`, `offset`), `RaytracedLight.x`, `y`, `z`, `pos` and `info`, and `LightFrame.camera`. Those of `Info` need `()` if it becomes a record.

`LightShadowProvider` needs default methods for `getHasEntityShadows` at least, which `RayQueryProvider` doesn't override.

## Changed outside of `rt`

Kotlin doesn't see static getters as properties, and `RayTracing` has no `INSTANCE` any more.

| File | Change |
|---|---|
| `config/HardwareRayTracing.kt` | `RayTracing.getNeedsRestart()`, `RayTracing.getFailure()` |
| `ambient/TracedIllumination.kt` | The same, and `RayTracing.getIlluminationScene()` |
| `clientqa/.../AmbientQa.java` | `RayTracing.fail` without `INSTANCE` |
| `clientqa/.../RayTracingQa.java` | `failure()` reads the static field `scene`. The names `scene`, `terrain`, `mesher` and `worker` are looked up by reflection there |

## Callers that didn't need a change

- `ambient/TracedIllumination.kt` passes Kotlin functions for `LongPredicate` and `TracedScene.EntityLighting`, and reads `getEntityLight`, `getSurfaceLight` and `getSurfaceTable` as properties.
- `ambient/AmbientLight.kt` makes a `LightSources`, `ambient/EntityIllumination.kt` uses `SurfaceTracer.MAX_ENTITIES` and `lightEntity`.
- `render/BlockLightRenderer.kt`, `Vibrancy.kt` and `VibrancyDebugInfo.kt` only call static methods.

`LightSources`, `RayBudget`, `RayTracing`, `SurfaceTracer` and `TracedScene` are public because of these callers. They were `internal` before, apart from `RayTracing`.

## Documents

`docs/changes/hardware-ray-tracing.md` still names the `.kt` files, and `docs/RT-DESIGN.md` has `RayTracing.needsRestart` and `RayTracing.failure`, which are `getNeedsRestart()` and `getFailure()` for Java.
