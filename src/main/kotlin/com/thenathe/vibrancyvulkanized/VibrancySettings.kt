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
    /** Highlights of block lights on blocks and items that have a material texture. */
    @JvmField
    var specularEnabled = true
    @JvmField
    var specularStrength = 1f
    /** Higher values make highlights smaller and sharper. */
    @JvmField
    var specularExponent = 1f
    @JvmField
    var flickerStrength = 1f

    @JvmField
    var entityShadowsEnabled = true
    @JvmField
    var blockEntityShadowsEnabled = true
    /** How far from the camera, in blocks, block lights cast entity shadows. */
    @JvmField
    var entityShadowDistance = 32
    @JvmField
    var maxEntityShadowLights = 24
    /** Leaves out the game's round shadows under entities that have real ones. */
    @JvmField
    var hideVanillaEntityShadows = true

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
    /** Whether sky light also shines on entities, not only on terrain. */
    @JvmField
    var skyLightOnEntities = true

    /** Whether lights shine on water, glass and other translucent surfaces. */
    @JvmField
    var translucentLightEnabled = true

    /** What happens to the light the game itself puts on terrain. Only ever a matter of looks. */
    @JvmField
    var vanillaLight = VanillaLightMode.UNCHANGED
}

enum class VanillaLightMode {
    UNCHANGED,
    SMOOTH
}
