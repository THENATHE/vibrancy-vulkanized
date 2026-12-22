package com.thenathe.vibrancyvulkanized

/**
 * Everything that can be tuned, in one place so that a config file and screen can be put on top later. All of it is read
 * every frame and can be changed at any time.
 */
object VibrancySettings {
    @JvmField
    var enabled = true

    @JvmField
    var raytracedLightsEnabled = true
    /** The nearest lights on screen are drawn, up to this many. */
    @JvmField
    var maxRaytracedLights = 400
    @JvmField
    var raytracedLightBrightness = 1f
    /** Shadow maps redrawn per frame because blocks changed or a light is new. */
    @JvmField
    var shadowMapUpdatesPerFrame = 8
    /** Shadow maps redrawn per frame because of animated textures such as water. Each light is redrawn at most once per tick. */
    @JvmField
    var animatedShadowMapUpdatesPerFrame = 8
    @JvmField
    var specularStrength = 1f
    @JvmField
    var flickerStrength = 1f
    /** Terrain shadows of block lights from ray tracing in place of shadow maps, where [com.thenathe.vibrancyvulkanized.rt.RayTracing] can. */
    @JvmField
    var rayTracingEnabled = false

    @JvmField
    var entityShadowsEnabled = true
    @JvmField
    var blockEntityShadowsEnabled = true
    /** How far from the camera, in blocks, block lights cast entity shadows. */
    @JvmField
    var entityShadowDistance = 32
    @JvmField
    var maxEntityShadowLights = 24

    @JvmField
    var subtleLightsEnabled = true
    @JvmField
    var subtleLightBrightness = 1f

    @JvmField
    var skyLightEnabled = true
    @JvmField
    var skyLightBrightness = 1f
    /** Width of the terrain shadow map. The tint and entity maps are half as wide. */
    @JvmField
    var skyLightResolution = 4096
    @JvmField
    var skyLightTranslucentEnabled = true
    /** How far from the camera, in blocks, entities cast sky light shadows. */
    @JvmField
    var skyLightEntityShadowDistance = 64
}
