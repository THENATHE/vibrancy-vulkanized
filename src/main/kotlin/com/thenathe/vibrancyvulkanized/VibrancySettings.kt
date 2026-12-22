package com.thenathe.vibrancyvulkanized

/**
 * The current value of everything that can be tuned. All of it is read every frame and can be changed at any time. The
 * values here are the defaults, the config file and screen know the ones listed in [config.VibrancyOptions].
 */
object VibrancySettings {
    /** Off means that the game looks as if the mod weren't there. */
    @JvmField
    var enabled = true
    /** Whether lights shine on water, glass and other translucent surfaces. */
    @JvmField
    var translucentLightEnabled = true

    /** Entity models are lit the same from every side, which leaves shading to the lights. */
    @JvmField
    var removeFaceShading = true
    /** Takes the game's even End flash out of the lightmap while sky light draws one with shadows. */
    @JvmField
    var hideEndFlash = true
    /** What happens to the light the game itself puts on terrain. Only ever a matter of looks. */
    @JvmField
    var vanillaLight = VanillaLightMode.UNCHANGED

    /** Light that bounces off surfaces. [GlobalIllumination.RAY_TRACED] is only a wish, like [hardwareRayTracing]. */
    @JvmField
    var globalIllumination = GlobalIllumination.OFF
    @JvmField
    var globalIlluminationStrength = 1f

    /** Reflections of lights and the sky on terrain, by how rough each block is and how shallow it is looked at. */
    @JvmField
    var fauxPbrEnabled = false
    @JvmField
    var fauxPbrStrength = 1f
    /** Light that comes from the side shows the relief of terrain's textures. */
    @JvmField
    var rakingLightEnabled = false
    @JvmField
    var rakingLightStrength = 1f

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

    /**
     * Only a wish, the device may not be able to. What it needs from the graphics driver is only asked for if this is on
     * when the game starts.
     */
    @JvmField
    var hardwareRayTracing = false
    /** The nearest lights are ray traced, on screen or not, up to this many. All others use their shadow maps. */
    @JvmField
    var maxRayTracedLights = 32
    /** How far from the camera, in blocks, lights are ray traced. */
    @JvmField
    var rayTracedLightDistance = 48
    /** Only sends rays where a light's shadow map leaves open whether a point is lit. */
    @JvmField
    var raysOnlyAtShadowEdges = true
    /** Reserved, entity shadows always come from shadow maps so far. */
    @JvmField
    var entityShadowMethod = EntityShadowMethod.SHADOW_MAPS
}

enum class VanillaLightMode {
    UNCHANGED,
    SMOOTH
}

enum class GlobalIllumination {
    OFF,
    ON,
    RAY_TRACED
}

enum class EntityShadowMethod {
    SHADOW_MAPS,
    RAY_TRACED
}
