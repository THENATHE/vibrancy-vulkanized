package com.thenathe.vibrancyvulkanized.config;

import static com.thenathe.vibrancyvulkanized.config.SettingCategory.BLOCK_LIGHTS;
import static com.thenathe.vibrancyvulkanized.config.SettingCategory.ENTITY_SHADOWS;
import static com.thenathe.vibrancyvulkanized.config.SettingCategory.GENERAL;
import static com.thenathe.vibrancyvulkanized.config.SettingCategory.RAY_TRACING;
import static com.thenathe.vibrancyvulkanized.config.SettingCategory.SKY_LIGHTS;

import com.google.gson.JsonPrimitive;
import com.thenathe.vibrancyvulkanized.EntityShadowMethod;
import com.thenathe.vibrancyvulkanized.GlobalIllumination;
import com.thenathe.vibrancyvulkanized.VanillaLightMode;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.ambient.TerrainShader;
import com.thenathe.vibrancyvulkanized.ambient.TracedIllumination;
import java.util.List;
import net.minecraft.network.chat.Component;

/**
 * Every setting that is saved and shown in the config screen, in the order of the screen. A new one needs a field in
 * {@link VibrancySettings}, an entry here and its texts in the language file.
 */
public final class VibrancyOptions {
    public static final List<Setting<?>> ALL = List.of(
            new BooleanSetting("general.modEnabled", GENERAL,
                    () -> VibrancySettings.enabled, value -> VibrancySettings.enabled = value),
            new BooleanSetting("general.translucentLight", GENERAL,
                    () -> VibrancySettings.translucentLightEnabled, value -> VibrancySettings.translucentLightEnabled = value),
            new FactorSetting("general.flickerStrength", GENERAL, 0f, 2f,
                    () -> VibrancySettings.flickerStrength, value -> VibrancySettings.flickerStrength = value),

            ChoiceSetting.ofEnum("appearance.vanillaLight", GENERAL, VanillaLightMode.class,
                    () -> VibrancySettings.vanillaLight, value -> VibrancySettings.vanillaLight = value)
                    .withUnavailableReason(TerrainShader.INSTANCE::unavailableReason),
            new BooleanSetting("appearance.removeFaceShading", GENERAL,
                    () -> VibrancySettings.removeFaceShading, value -> VibrancySettings.removeFaceShading = value),
            new BooleanSetting("appearance.hideEndFlash", GENERAL,
                    () -> VibrancySettings.hideEndFlash, value -> VibrancySettings.hideEndFlash = value),

            ChoiceSetting.ofEnum("globalIllumination.mode", GENERAL, GlobalIllumination.class,
                    () -> VibrancySettings.globalIllumination, value -> VibrancySettings.globalIllumination = value)
                    .withNotice(TracedIllumination.INSTANCE::notice)
                    .withUnavailableValues(TracedIllumination.INSTANCE::isUnavailable)
                    .withUnavailableReason(TerrainShader.INSTANCE::unavailableReason),
            new FactorSetting("globalIllumination.strength", GENERAL, 0.25f, 2f,
                    () -> VibrancySettings.globalIlluminationStrength, value -> VibrancySettings.globalIlluminationStrength = value)
                    .withUnavailableReason(TerrainShader.INSTANCE::unavailableReason),

            new BooleanSetting("fauxPbr.enabled", GENERAL,
                    () -> VibrancySettings.fauxPbrEnabled, value -> VibrancySettings.fauxPbrEnabled = value),
            new FactorSetting("fauxPbr.strength", GENERAL, 0.25f, 2f,
                    () -> VibrancySettings.fauxPbrStrength, value -> VibrancySettings.fauxPbrStrength = value),
            new BooleanSetting("rakingLight.enabled", GENERAL,
                    () -> VibrancySettings.rakingLightEnabled, value -> VibrancySettings.rakingLightEnabled = value),
            new FactorSetting("rakingLight.strength", GENERAL, 0.25f, 2f,
                    () -> VibrancySettings.rakingLightStrength, value -> VibrancySettings.rakingLightStrength = value),

            new BooleanSetting("blockLights.raytraced.enabled", BLOCK_LIGHTS,
                    () -> VibrancySettings.raytracedLightsEnabled, value -> VibrancySettings.raytracedLightsEnabled = value),
            new FactorSetting("blockLights.raytraced.brightness", BLOCK_LIGHTS, 0.1f, 2f,
                    () -> VibrancySettings.raytracedLightBrightness, value -> VibrancySettings.raytracedLightBrightness = value),
            new IntSetting("blockLights.raytraced.maxRendered", BLOCK_LIGHTS, 25, 1000, 25,
                    () -> VibrancySettings.maxRaytracedLights, value -> VibrancySettings.maxRaytracedLights = value)
                    .withLowEndDefault(200),
            new IntSetting("blockLights.raytraced.updatesPerFrame", BLOCK_LIGHTS, 1, 32, 1,
                    () -> VibrancySettings.shadowMapUpdatesPerFrame, value -> VibrancySettings.shadowMapUpdatesPerFrame = value)
                    .withLowEndDefault(4),
            new IntSetting("blockLights.raytraced.animatedUpdatesPerFrame", BLOCK_LIGHTS, 0, 32, 1,
                    () -> VibrancySettings.animatedShadowMapUpdatesPerFrame, value -> VibrancySettings.animatedShadowMapUpdatesPerFrame = value)
                    .withLowEndDefault(2),
            new BooleanSetting("blockLights.subtle.enabled", BLOCK_LIGHTS,
                    () -> VibrancySettings.subtleLightsEnabled, value -> VibrancySettings.subtleLightsEnabled = value),
            new FactorSetting("blockLights.subtle.brightness", BLOCK_LIGHTS, 0.1f, 2f,
                    () -> VibrancySettings.subtleLightBrightness, value -> VibrancySettings.subtleLightBrightness = value),
            new BooleanSetting("specularReflections.enabled", BLOCK_LIGHTS,
                    () -> VibrancySettings.specularEnabled, value -> VibrancySettings.specularEnabled = value),
            new FactorSetting("specularReflections.strength", BLOCK_LIGHTS, 0f, 2f,
                    () -> VibrancySettings.specularStrength, value -> VibrancySettings.specularStrength = value),
            new FactorSetting("specularReflections.exponent", BLOCK_LIGHTS, 0.25f, 4f, 0.25f,
                    () -> VibrancySettings.specularExponent, value -> VibrancySettings.specularExponent = value),

            new BooleanSetting("skyLights.enabled", SKY_LIGHTS,
                    () -> VibrancySettings.skyLightEnabled, value -> VibrancySettings.skyLightEnabled = value),
            new FactorSetting("skyLights.brightness", SKY_LIGHTS, 0.1f, 2f,
                    () -> VibrancySettings.skyLightBrightness, value -> VibrancySettings.skyLightBrightness = value),
            new ChoiceSetting<>("skyLights.resolution", SKY_LIGHTS, List.of(1024, 2048, 4096, 8192),
                    JsonPrimitive::new, value -> Component.literal(value.toString()),
                    () -> VibrancySettings.skyLightResolution, value -> VibrancySettings.skyLightResolution = value)
                    .withLowEndDefault(2048),
            new BooleanSetting("skyLights.translucentEnabled", SKY_LIGHTS,
                    () -> VibrancySettings.skyLightTranslucentEnabled, value -> VibrancySettings.skyLightTranslucentEnabled = value),
            new BooleanSetting("skyLights.onEntities", SKY_LIGHTS,
                    () -> VibrancySettings.skyLightOnEntities, value -> VibrancySettings.skyLightOnEntities = value),
            new IntSetting("skyLights.entityShadowDistance", SKY_LIGHTS, 8, 192, 8, IntSetting.BLOCKS,
                    () -> VibrancySettings.skyLightEntityShadowDistance, value -> VibrancySettings.skyLightEntityShadowDistance = value)
                    .withLowEndDefault(32),

            new BooleanSetting("entityShadows.enabled", ENTITY_SHADOWS,
                    () -> VibrancySettings.entityShadowsEnabled, value -> VibrancySettings.entityShadowsEnabled = value),
            new BooleanSetting("entityShadows.blockEntityShadows", ENTITY_SHADOWS,
                    () -> VibrancySettings.blockEntityShadowsEnabled, value -> VibrancySettings.blockEntityShadowsEnabled = value)
                    .withLowEndDefault(false),
            new BooleanSetting("entityShadows.hideVanillaShadows", ENTITY_SHADOWS,
                    () -> VibrancySettings.hideVanillaEntityShadows, value -> VibrancySettings.hideVanillaEntityShadows = value),
            new IntSetting("entityShadows.distance", ENTITY_SHADOWS, 8, 128, 8, IntSetting.BLOCKS,
                    () -> VibrancySettings.entityShadowDistance, value -> VibrancySettings.entityShadowDistance = value)
                    .withLowEndDefault(24),
            new IntSetting("entityShadows.maxLights", ENTITY_SHADOWS, 1, 100, 1,
                    () -> VibrancySettings.maxEntityShadowLights, value -> VibrancySettings.maxEntityShadowLights = value)
                    .withLowEndDefault(8),

            new BooleanSetting("rayTracing.enabled", RAY_TRACING,
                    () -> VibrancySettings.hardwareRayTracing, value -> VibrancySettings.hardwareRayTracing = value)
                    .withNotice(HardwareRayTracing::notice)
                    .withUnavailableReason(HardwareRayTracing::unavailableReason),
            new IntSetting("rayTracing.maxLights", RAY_TRACING, 8, 400, 8,
                    () -> VibrancySettings.maxRayTracedLights, value -> VibrancySettings.maxRayTracedLights = value)
                    .withLowEndDefault(8)
                    .withUnavailableReason(HardwareRayTracing::unavailableReason),
            new IntSetting("rayTracing.distance", RAY_TRACING, 8, 256, 8, IntSetting.BLOCKS,
                    () -> VibrancySettings.rayTracedLightDistance, value -> VibrancySettings.rayTracedLightDistance = value)
                    .withLowEndDefault(24)
                    .withUnavailableReason(HardwareRayTracing::unavailableReason),
            new BooleanSetting("rayTracing.onlyShadowEdges", RAY_TRACING,
                    () -> VibrancySettings.raysOnlyAtShadowEdges, value -> VibrancySettings.raysOnlyAtShadowEdges = value)
                    .withUnavailableReason(HardwareRayTracing::unavailableReason),
            ChoiceSetting.ofEnum("rayTracing.entityShadowMethod", RAY_TRACING, EntityShadowMethod.class,
                    () -> VibrancySettings.entityShadowMethod, value -> VibrancySettings.entityShadowMethod = value)
                    .withUnavailableReason(() -> Component.translatable("config.vibrancy.unavailable.later_version"))
    );

    private VibrancyOptions() {
    }
}
