# Boundaries of the render packages

What has to be changed once the other packages are Java as well. `render/` and the file directly in `com.thenathe.vibrancyvulkanized` have no Kotlin left.

## Calls from render/ into Kotlin

| Where | Written now | Once the other side is Java |
|---|---|---|
| `VisibleTerrain`, `SkyShadowMapProvider` | `Vibrancy.INSTANCE.getSectionManager()` | Static |
| `VanillaEntityShadows` | `SkyLight.INSTANCE.isRendered()`, `.getLightColor()` | Static |
| `BlockLightRenderer` | `RayTracing.INSTANCE.provider`, `.update`, `.fail`, `.close` | Static |
| `BlockLightRenderer` | `RayBudget.INSTANCE.count(List<Double>, …)`, `.share(Float, …)` | Static. Has to stay public, as this is another package |
| `LightPipelines`, `BlockLightRenderer` | `SurfaceShading.INSTANCE.variant`, `.configure`, `.isUsedBy`, `.giveUp`, `.bind` | Static |
| `BlockLightRenderer`, `EntityShadowMaps`, `ShadowMapProvider`, `SkyShadowMapProvider` | `ShadowMap.update(…, pass -> { …; return Unit.INSTANCE; })`, five places | Without the return, with `Supplier<String>` and `Consumer<RenderPass>`. Then remove `import kotlin.Unit` |
| `EntityGeometry` | `new Offenders<>(String, EntityGeometry::describe)` | Compiles with a `Function<T, String>` |
| `EntityGeometry` | `offenders.contains` and `offenders.onFailure` with a `try` around the work | Stay as they are. `Offenders.guard` was inline and takes a lambda, which would be allocated for every model of every frame. Both methods have to stay public |
| `BlockLightRenderer`, `EntityShadowMaps`, `EntityGeometry` | `light.getHasTranslucentDraws()`, `getWantsRays()`, `getTracedShare()`, `getAnimatedCutout()`, `getSections()`, `getAnimatedTextures()`, `getEntityShadows()` and the setters | Whatever `RaytracedLight` calls them. Its fields (`distanceSquared`, `collectDirty`, `x`, `info.radius`) are read directly, and so is `BlockLightStorage.raytracedLights` |

`ShadowMap.getEmpty()`, `Vibrancy.id`, `Vibrancy.solidPasses`, `Vibrancy.drawCallsThisFrame` and the like are static already.

## Edits outside of the packages

- `ShadowMap.kt`: `@JvmOverloads` on `update`, for the overload without a clear colour. The Java class needs both.
- `RaytracedLight.kt`, `SkyLight.kt`, `EntityIllumination.kt`: the loop over entity batches, see below, and getters.
- `SkyLight.kt`: `VisibleTerrain.draw` in place of `drawVisibleTerrain`, and no named arguments for `LightPipelines.skyLight`.
- `RayQueryProvider.kt`: overrides methods in place of properties.
- `SurfaceTracer.kt`: keeps what `PushConstants.begin()` returns.
- `SubtleLightSection.kt`: calls `SubtleLightAtlas.Grid` by its name.
- `Vibrancy.kt`: `EntityMaterials.INSTANCE` for the reload listener, `BlockLightRenderer.getVisible()`.
- `VibrancyDebugInfo.kt`: getters.
- `AtlasManagerMixin.java`, and `VibrancyQa`, `RayTracingQa`, `TimingQa` in `src/clientqa`: no `INSTANCE` for `WaterTransmission`, `BlockLightRenderer` and `EntityShadowMaps`.

## What callers find in place of the Kotlin versions

All former objects are classes with static members, so `X.INSTANCE.getY()` becomes `X.getY()`. The names of getters are the same as Kotlin made them, except for these:

| Kotlin | Java |
|---|---|
| `drawVisibleTerrain(…)` in `VisibleTerrain.kt` | `VisibleTerrain.draw(…)` |
| `IntBuffer.drawInterleaved(…)` in `QuadDraws.kt` | `QuadDraws.drawInterleaved(IntBuffer, …)`, only for the package |
| `QuadIndices` in `DrawList.kt` | A file of its own |
| `EntityGeometry.drawBatches(…)`, `EntityBatch.collect { … }` | Gone, see below |
| `SubtleLightFalloff.forEachBlock { … }` | A loop up to `SubtleLightFalloff.BLOCKS` with `offsetX`, `offsetY`, `offsetZ` and `strengthAt` |
| `EntityMaterials` as a listener | `EntityMaterials.INSTANCE`, everything else in it is static |
| `PushConstants.vec4(…)` on the object | On what `PushConstants.begin()` returns |
| Default arguments in `LightPipelines` | All arguments, null for the terrain format |
| `LightShadowProvider.hasShadowData`, `.hasEntityShadows` | `hasShadowData()`, `hasEntityShadows()`, without `get` |
| `EntityGeometry.Entry.hasDraws`, `.castsTint`, `EntityBatch.hasLightLevel`, `.size` | `hasDraws()`, `castsTint()`, `hasLightLevel()`, `size()` |
| Fields of `ScissorRect`, `EntityBatch.Key`, `EntityShadowMaps.Row` | Records: `rect.x()`, `batch.key.isTranslucent()`, `row.index()`, `row.flags()` |

### Drawing entity batches

`drawBatches` and `collect` were inline functions, so their lambdas cost nothing. As ordinary methods they would allocate for every light in every frame. Callers have the loop themselves now:

```java
VertexFormat format = null;
boolean isUsable = false;

for (EntityBatch batch : EntityGeometry.getBatches()) {
    if (batch.key.isTranslucent() != translucent) {
        continue;
    }

    if (batch.key.format() != format) {
        format = batch.key.format();
        isUsable = EntityGeometry.usePipeline(pass, LightPipelines.blockLight(shadows, format, translucent));
    }

    if (!isUsable) {
        continue;
    }

    for (int part = 0; part < batch.size(); part++) {
        if (isLit(batch.entry(part), translucent)) {
            batch.collect(part);
        }
    }

    if (!QuadDraws.isEmpty()) {
        // push constants, textures
        QuadDraws.draw(pass);
    }
}
```

The loops in `RaytracedLight.kt`, `SkyLight.kt` and `EntityIllumination.kt` on this branch can be taken over line by line. The one in `RaytracedLight` also gives up rays and returns when a pipeline with rays is rejected.
