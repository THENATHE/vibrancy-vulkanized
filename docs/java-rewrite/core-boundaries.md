# Boundaries of the core packages

What integration has to change once all four parts are Java. "Core" is `com.thenathe.vibrancyvulkanized.config`,
`config.screen` and `resources`, and everything in `net.typho.vibrancy`.

## fabric.mod.json

Both entry points are plain Java classes with a public constructor without arguments. The Kotlin adapter still accepts them,
which is why nothing had to change yet. When the last Kotlin file is gone, replace

```json
"client": [ { "adapter": "kotlin", "value": "net.typho.vibrancy.Vibrancy" } ],
"modmenu": [ { "adapter": "kotlin", "value": "com.thenathe.vibrancyvulkanized.config.ModMenuIntegration" } ]
```

with

```json
"client": [ "net.typho.vibrancy.Vibrancy" ],
"modmenu": [ "com.thenathe.vibrancyvulkanized.config.ModMenuIntegration" ]
```

and remove `"fabric-language-kotlin": ">=1.13.12"` from `depends`.

## Calls from core Java into Kotlin of other packages

For objects that become classes with static members, drop `.INSTANCE` or `.Companion`. Line numbers are those of the commit
that adds this file.

| Expression | Where |
| --- | --- |
| `AmbientLight.INSTANCE.stop` | Vibrancy.java:286, Vibrancy.java:420 |
| `AmbientLight.INSTANCE.prepare` | Vibrancy.java:316 |
| `AmbientLight.INSTANCE.describe` | VibrancyDebugInfo.java:76 |
| `AmbientTerrain.INSTANCE.retry` | Vibrancy.java:472 |
| `BlockLightRenderer.INSTANCE.bindTerrainTextures` | SkyLight.java:188, SubtleLightStorage.java:174 |
| `BlockLightRenderer.INSTANCE.getVisible` | Vibrancy.java:273, VibrancyDebugInfo.java:61 |
| `BlockLightRenderer.INSTANCE.reaches` | Vibrancy.java:280 |
| `BlockLightRenderer.INSTANCE.stop` | Vibrancy.java:287 |
| `BlockLightRenderer.INSTANCE.prepare` | Vibrancy.java:308 |
| `BlockLightRenderer.INSTANCE.render` | Vibrancy.java:336 |
| `BlockLightRenderer.INSTANCE.renderEntities` | Vibrancy.java:351 |
| `BlockLightRenderer.INSTANCE.close` | Vibrancy.java:416 |
| `BlockLightRenderer.INSTANCE.invalidate` | BlockLightStorage.java:100, VibrancyDebugInfo.java:127 |
| `BlockLightRenderer.INSTANCE.release` | RaytracedLight.java:156 |
| `BlockLightRenderer.INSTANCE.bindShadows` | RaytracedLight.java:398, RaytracedLight.java:439 |
| `BlockLightRenderer.INSTANCE.bindGeometry` | RaytracedLight.java:427 |
| `BlockLightRenderer.INSTANCE.getShadowMaps` | RaytracedLight.java:456, VibrancyDebugInfo.java:69, VibrancyDebugInfo.java:151 |
| `BlockLightRenderer.INSTANCE.giveUpRays` | RaytracedLight.java:458 |
| `BlockLightRenderer.INSTANCE::isTraced` | VibrancyDebugInfo.java:61 |
| `BlockLightRenderer.INSTANCE.getCollected` | VibrancyDebugInfo.java:67 |
| `BlockLightRenderer.INSTANCE.getRendered` | VibrancyDebugInfo.java:73 |
| `BlockLightRenderer.INSTANCE.getTotal` | VibrancyDebugInfo.java:73 |
| `CubeShadowProjection.INSTANCE.isInRadius` | RaytracedLight.java:203 |
| `DrawList.Builder.INSTANCE.add` | RaytracedLight.java:338, SubtleLightSection.java:138 |
| `DrawList.Builder.INSTANCE.build` | RaytracedLight.java:343, SubtleLightSection.java:142 |
| `EntityGeometry.INSTANCE.getBatches` | SkyLight.java:219, RaytracedLight.java:445 |
| `EntityGeometry.INSTANCE.bindVertices` | SkyLight.java:229, RaytracedLight.java:455 |
| `EntityGeometry.INSTANCE.extract` | Vibrancy.java:276 |
| `EntityGeometry.INSTANCE.stop` | Vibrancy.java:289 |
| `EntityGeometry.INSTANCE.build` | Vibrancy.java:307 |
| `EntityGeometry.INSTANCE.endFrame` | Vibrancy.java:394 |
| `EntityGeometry.INSTANCE.close` | Vibrancy.java:418 |
| `EntityGeometry.INSTANCE.retry` | Vibrancy.java:471 |
| `EntityGeometry.INSTANCE.getEntries` | RaytracedLight.java:495 |
| `EntityGeometry.INSTANCE.getLastEntryCount` | VibrancyDebugInfo.java:71 |
| `EntityIllumination.INSTANCE.isActive` | Vibrancy.java:274 |
| `EntityIllumination.INSTANCE.render` | Vibrancy.java:353 |
| `EntityMaterials.INSTANCE` | Vibrancy.java:467 |
| `EntityShadowMaps.INSTANCE.close` | Vibrancy.java:288 |
| `EntityShadowMaps.INSTANCE.getCount` | VibrancyDebugInfo.java:71 |
| `LightLimit.INSTANCE.approach` | RaytracedLight.java:182 |
| `LightPipelines.INSTANCE.skyLight` | SkyLight.java:182, SkyLight.java:226 |
| `LightPipelines.INSTANCE.skySheen` | SkyLight.java:182 |
| `LightPipelines.INSTANCE.use` | SkyLight.java:184, SkyLight.java:226, RaytracedLight.java:452, SubtleLightStorage.java:170 |
| `LightPipelines.INSTANCE.retry` | Vibrancy.java:470 |
| `LightPipelines.INSTANCE.blockLight` | RaytracedLight.java:452 |
| `LightPipelines.INSTANCE.subtleLight` | SubtleLightStorage.java:170 |
| `PushConstants.INSTANCE.begin` | SkyLight.java:193, SkyLight.java:269, RaytracedLight.java:410, RaytracedLight.java:464, SubtleLightSection.java:226 |
| `QuadDraws.INSTANCE.isEmpty` | SkyLight.java:251, RaytracedLight.java:491 |
| `QuadDraws.INSTANCE.draw` | SkyLight.java:253, SkyLight.java:263, RaytracedLight.java:478 |
| `QuadIndices.INSTANCE.upload` | Vibrancy.java:317 |
| `QuadIndices.INSTANCE.bind` | SubtleLightStorage.java:175 |
| `RayTracing.INSTANCE.init` | Vibrancy.java:427 |
| `ScissorRect.Companion.aroundCube` | RaytracedLight.java:374 |
| `SpriteScaling.INSTANCE.scale` | Vibrancy.java:151 |
| `SubtleLightAtlas.INSTANCE.close` | Vibrancy.java:419 |
| `SubtleLightAtlas.INSTANCE.free` | SubtleLightSection.java:80 |
| `SubtleLightAtlas.INSTANCE.allocate` | SubtleLightSection.java:202 |
| `SubtleLightAtlas.INSTANCE.getPageCount` | VibrancyDebugInfo.java:82 |
| `SubtleLightAtlas.Grid.INSTANCE` | SubtleLightSection.java:163 |
| `SurfaceFiles.INSTANCE` | Vibrancy.java:468 |
| `SurfaceShading.INSTANCE.getHasSkySheen` | SkyLight.java:178 |
| `SurfaceShading.INSTANCE.close` | Vibrancy.java:292, Vibrancy.java:421 |
| `SurfaceShading.INSTANCE.prepare` | Vibrancy.java:315 |
| `SurfaceShading.INSTANCE.retry` | Vibrancy.java:473 |
| `TerrainShader.INSTANCE::unavailableReason` | VibrancyOptions.java:34, VibrancyOptions.java:44, VibrancyOptions.java:47 |
| `TracedIllumination.INSTANCE::notice` | VibrancyOptions.java:42 |
| `TracedIllumination.INSTANCE::isUnavailable` | VibrancyOptions.java:43 |
| `TranslucentDepth.INSTANCE.render` | Vibrancy.java:372 |
| `Unit.INSTANCE` | SkyLight.java:204 |
| `WaterTransmission.INSTANCE.isWater` | AtlasManagerMixin.java:90 |
| `WaterTransmission.INSTANCE.soften` | AtlasManagerMixin.java:91 |

Written for Kotlin in another way:

- `SkyLight.java`: `VisibleTerrainKt.drawVisibleTerrain(pass, pipeline, translucent, region -> { ...; return Unit.INSTANCE; })`.
  Needs the new class name, a `Consumer<RenderRegion>` without the `return`, and the imports of `VisibleTerrainKt` and
  `kotlin.Unit` removed. These are the only uses of the Kotlin library in core.
- `SkyLight.renderEntities` and `RaytracedLight.renderDynamic` have the loops of `EntityGeometry.drawBatches` and
  `EntityBatch.collect` written out, because those were inline functions and a lambda would be allocated for every light. If
  the Java versions of these two take lambdas, leave the loops in core as they are.
- `SkyLight.java` and `Vibrancy.java` call `close()` on a `SkyShadowProvider` without catching anything. The Java interface
  has to redeclare it as `void close();`, `AutoCloseable` alone declares `throws Exception`.

Already called as statics, so these have to stay static: `RayTracing.unavailableReason()`, `getNeedsRestart()`,
`getFailure()` and `describe()`, `DrawMode.getCurrent()`, `EntityIllumination.DISTANCE`, and, from the mixins,
`EntityFaceShading.addUnshaded` and `choose`.

Properties of Kotlin classes are called by their getters (`getBatches()`, `getEntries()`, `getVisible()`, `getHasSkySheen()`).
If a class becomes a record, its accessors lose the `get`.

## Changes to files outside of core

Only call sites, apart from `SkyShadowProvider`.

| File | Change |
| --- | --- |
| `render/SkyShadowProvider.kt` | `override fun close()` added, so that Java sees no checked exception |
| `render/BlockLightRenderer.kt`, `EntityShadowMaps.kt`, `ShadowMapProvider.kt`, `SkyShadowMapProvider.kt` | `ShadowMap.empty` is `ShadowMap.getEmpty()` |
| `render/SkyShadowMapProvider.kt`, `VisibleTerrain.kt` | `Vibrancy.sectionManager` is `Vibrancy.getSectionManager()` |
| `render/VanillaEntityShadows.kt`, `ambient/AmbientLight.kt`, `surface/SurfaceShading.kt` | `SkyLight.isRendered`, `lightColor` and `lightDirection` are `isRendered()`, `getLightColor()` and `getLightDirection()` |
| `src/clientqa/.../AmbientQa.java`, `VibrancyQa.java` | no `INSTANCE` or `Companion` for `SkyLight`, `RaytracedLight`, `SubtleLightStorage` and `ShadowMap` |

A branch that converts one of these files conflicts with the edit here. Take the Java file and use the calls below.

## What Java of other packages has to call in core

Kotlin still reads the getters of instances as properties, Java has to use these names.

| Kotlin | Java |
| --- | --- |
| `Vibrancy.sectionManager`, `transmissionAtlas`, `sectionsChangedLastFrame` | `Vibrancy.getSectionManager()`, `getTransmissionAtlas()`, `getSectionsChangedLastFrame()` |
| `Vibrancy.id(...)`, `solidPasses`, `translucentPasses`, `drawCallsThisFrame`, `allBlockLightStorages`, `materialAtlasId`, `materialAtlasLocation`, `transmissionAtlasId`, `transmissionAtlasLocation` | the same, static |
| extension `RenderSection.isVisible(viewport)` | `Vibrancy.isVisible(section, viewport)` |
| extensions `SpriteContents.copyWithName(...)`, `scaledTo(...)` | `Vibrancy.copyWithName(contents, ...)`, `Vibrancy.scaledTo(contents, ...)` |
| `SkyLight.isRendered`, `lightDirection`, `lightColor`, `shadows` | `SkyLight.isRendered()`, `getLightDirection()`, `getLightColor()`, `getShadows()`, `setShadows(...)` |
| `ShadowMap.empty`, `ShadowMap.count` | `ShadowMap.getEmpty()`, `ShadowMap.getCount()` |
| `ShadowMap.update(label) { ... }` | `update(label, draw)` or `update(label, clearColor, draw)`, plain functional interfaces |
| `RaytracedLight.count`, `SubtleLightSection.count` | `RaytracedLight.getCount()`, `SubtleLightSection.getCount()` |
| `BlockLightType.Raytraced`, `BlockLightType.Subtle` as objects | `BlockLightType.Raytraced.INSTANCE`, static `registry` and `id` |
| `BlockLightInfoLoader`, `SkyLightInfoLoader` as objects | `.INSTANCE` as the reload listener, the rest is static |
| properties of `Info` of block and sky lights | record accessors, `info.radius()` instead of `getRadius()` |
| `StateFunction.default` | `defaultValue()` |
| extension `JsonObject.mergeFrom(other)` | `JsonInheritance.mergeInto(json, other)` |
| `VibrancyOptions.all`, `VibrancyConfig.store` | `VibrancyOptions.ALL`, `VibrancyConfig.getStore()` |
| `SettingsStore.default(setting)` | `SettingsStore.defaultOf(setting)` |
