package com.thenathe.vibrancyvulkanized;

import com.thenathe.vibrancyvulkanized.config.VibrancyOptions;

/**
 * The current value of everything that can be tuned. All of it is read every frame and can be changed at any time. The
 * values here are the defaults, the config file and screen know the ones listed in {@link VibrancyOptions}.
 */
public final class VibrancySettings {
    /** Off means that the game looks as if the mod weren't there. */
    public static boolean enabled = true;
    /** Whether lights shine on water, glass and other translucent surfaces. */
    public static boolean translucentLightEnabled = true;

    /** Entity models are lit the same from every side, which leaves shading to the lights. */
    public static boolean removeFaceShading = true;
    /** Takes the game's even End flash out of the lightmap while sky light draws one with shadows. */
    public static boolean hideEndFlash = true;
    /** What happens to the light the game itself puts on terrain. Only ever a matter of looks. */
    public static VanillaLightMode vanillaLight = VanillaLightMode.UNCHANGED;

    /** Light that bounces off surfaces. {@link GlobalIllumination#RAY_TRACED} is only a wish, like {@link #hardwareRayTracing}. */
    public static GlobalIllumination globalIllumination = GlobalIllumination.OFF;
    public static float globalIlluminationStrength = 1.0F;

    /** Reflections of lights and the sky on terrain, by how rough each block is and how shallow it is looked at. */
    public static boolean fauxPbrEnabled = false;
    public static float fauxPbrStrength = 1.0F;
    /** Light that comes from the side shows the relief of terrain's textures. */
    public static boolean rakingLightEnabled = false;
    public static float rakingLightStrength = 1.0F;

    public static boolean raytracedLightsEnabled = true;
    /** The nearest lights on screen are drawn, up to this many. */
    public static int maxRaytracedLights = 400;
    public static float raytracedLightBrightness = 1.0F;
    /** Shadow maps redrawn per frame because blocks changed or a light is new. */
    public static int shadowMapUpdatesPerFrame = 8;
    /** Shadow maps redrawn per frame because of animated textures such as water. Each light is redrawn at most once per tick. */
    public static int animatedShadowMapUpdatesPerFrame = 8;
    /** Highlights of block lights on blocks and items that have a material texture. */
    public static boolean specularEnabled = true;
    public static float specularStrength = 1.0F;
    /** Higher values make highlights smaller and sharper. */
    public static float specularExponent = 1.0F;
    public static float flickerStrength = 1.0F;

    public static boolean entityShadowsEnabled = true;
    public static boolean blockEntityShadowsEnabled = true;
    /** How far from the camera, in blocks, block lights cast entity shadows. */
    public static int entityShadowDistance = 32;
    public static int maxEntityShadowLights = 24;
    /** Leaves out the game's round shadows under entities that have real ones. */
    public static boolean hideVanillaEntityShadows = true;

    public static boolean subtleLightsEnabled = true;
    public static float subtleLightBrightness = 1.0F;

    public static boolean skyLightEnabled = true;
    public static float skyLightBrightness = 1.0F;
    /** Width of the terrain shadow map. The tint and entity maps are half as wide. */
    public static int skyLightResolution = 4096;
    public static boolean skyLightTranslucentEnabled = true;
    /** How far from the camera, in blocks, entities cast sky light shadows. */
    public static int skyLightEntityShadowDistance = 64;
    /** Whether sky light also shines on entities, not only on terrain. */
    public static boolean skyLightOnEntities = true;

    /**
     * Only a wish, the device may not be able to. What it needs from the graphics driver is only asked for if this is on
     * when the game starts.
     */
    public static boolean hardwareRayTracing = false;
    /** The nearest lights are ray traced, on screen or not, up to this many. All others use their shadow maps. */
    public static int maxRayTracedLights = 32;
    /** How far from the camera, in blocks, lights are ray traced. */
    public static int rayTracedLightDistance = 48;
    /** Only sends rays where a light's shadow map leaves open whether a point is lit. */
    public static boolean raysOnlyAtShadowEdges = true;
    /** Reserved, entity shadows always come from shadow maps so far. */
    public static EntityShadowMethod entityShadowMethod = EntityShadowMethod.SHADOW_MAPS;

    private VibrancySettings() {
    }
}
