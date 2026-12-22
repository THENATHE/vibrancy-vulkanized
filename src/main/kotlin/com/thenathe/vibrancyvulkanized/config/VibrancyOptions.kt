package com.thenathe.vibrancyvulkanized.config

import com.google.gson.JsonPrimitive
import com.thenathe.vibrancyvulkanized.VibrancySettings
import com.thenathe.vibrancyvulkanized.ambient.TerrainShader
import com.thenathe.vibrancyvulkanized.ambient.TracedIllumination
import com.thenathe.vibrancyvulkanized.config.SettingCategory.BLOCK_LIGHTS
import com.thenathe.vibrancyvulkanized.config.SettingCategory.ENTITY_SHADOWS
import com.thenathe.vibrancyvulkanized.config.SettingCategory.GENERAL
import com.thenathe.vibrancyvulkanized.config.SettingCategory.RAY_TRACING
import com.thenathe.vibrancyvulkanized.config.SettingCategory.SKY_LIGHTS
import net.minecraft.network.chat.Component

/**
 * Every setting that is saved and shown in the config screen, in the order of the screen. A new one needs a field in
 * [VibrancySettings], an entry here and its texts in the language file.
 */
object VibrancyOptions {
    val all: List<Setting<*>> = listOf(
        BooleanSetting("general.modEnabled", GENERAL, VibrancySettings::enabled),
        BooleanSetting("general.translucentLight", GENERAL, VibrancySettings::translucentLightEnabled),
        FactorSetting("general.flickerStrength", GENERAL, VibrancySettings::flickerStrength, 0f..2f),

        ChoiceSetting.ofEnum("appearance.vanillaLight", GENERAL, VibrancySettings::vanillaLight, unavailableReason = TerrainShader::unavailableReason),
        BooleanSetting("appearance.removeFaceShading", GENERAL, VibrancySettings::removeFaceShading),
        BooleanSetting("appearance.hideEndFlash", GENERAL, VibrancySettings::hideEndFlash),

        ChoiceSetting.ofEnum(
            "globalIllumination.mode",
            GENERAL,
            VibrancySettings::globalIllumination,
            notice = TracedIllumination::notice,
            isUnavailable = TracedIllumination::isUnavailable,
            unavailableReason = TerrainShader::unavailableReason
        ),
        FactorSetting(
            "globalIllumination.strength",
            GENERAL,
            VibrancySettings::globalIlluminationStrength,
            0.25f..2f,
            unavailableReason = TerrainShader::unavailableReason
        ),

        BooleanSetting("fauxPbr.enabled", GENERAL, VibrancySettings::fauxPbrEnabled),
        FactorSetting("fauxPbr.strength", GENERAL, VibrancySettings::fauxPbrStrength, 0.25f..2f),
        BooleanSetting("rakingLight.enabled", GENERAL, VibrancySettings::rakingLightEnabled),
        FactorSetting("rakingLight.strength", GENERAL, VibrancySettings::rakingLightStrength, 0.25f..2f),

        BooleanSetting("blockLights.raytraced.enabled", BLOCK_LIGHTS, VibrancySettings::raytracedLightsEnabled),
        FactorSetting("blockLights.raytraced.brightness", BLOCK_LIGHTS, VibrancySettings::raytracedLightBrightness, 0.1f..2f),
        IntSetting("blockLights.raytraced.maxRendered", BLOCK_LIGHTS, VibrancySettings::maxRaytracedLights, 25..1000, 25, lowEndDefault = 200),
        IntSetting("blockLights.raytraced.updatesPerFrame", BLOCK_LIGHTS, VibrancySettings::shadowMapUpdatesPerFrame, 1..32, lowEndDefault = 4),
        IntSetting("blockLights.raytraced.animatedUpdatesPerFrame", BLOCK_LIGHTS, VibrancySettings::animatedShadowMapUpdatesPerFrame, 0..32, lowEndDefault = 2),
        BooleanSetting("blockLights.subtle.enabled", BLOCK_LIGHTS, VibrancySettings::subtleLightsEnabled),
        FactorSetting("blockLights.subtle.brightness", BLOCK_LIGHTS, VibrancySettings::subtleLightBrightness, 0.1f..2f),
        BooleanSetting("specularReflections.enabled", BLOCK_LIGHTS, VibrancySettings::specularEnabled),
        FactorSetting("specularReflections.strength", BLOCK_LIGHTS, VibrancySettings::specularStrength, 0f..2f),
        FactorSetting("specularReflections.exponent", BLOCK_LIGHTS, VibrancySettings::specularExponent, 0.25f..4f, 0.25f),

        BooleanSetting("skyLights.enabled", SKY_LIGHTS, VibrancySettings::skyLightEnabled),
        FactorSetting("skyLights.brightness", SKY_LIGHTS, VibrancySettings::skyLightBrightness, 0.1f..2f),
        ChoiceSetting(
            "skyLights.resolution",
            SKY_LIGHTS,
            VibrancySettings::skyLightResolution,
            listOf(1024, 2048, 4096, 8192),
            { JsonPrimitive(it) },
            { Component.literal(it.toString()) },
            lowEndDefault = 2048
        ),
        BooleanSetting("skyLights.translucentEnabled", SKY_LIGHTS, VibrancySettings::skyLightTranslucentEnabled),
        BooleanSetting("skyLights.onEntities", SKY_LIGHTS, VibrancySettings::skyLightOnEntities),
        IntSetting("skyLights.entityShadowDistance", SKY_LIGHTS, VibrancySettings::skyLightEntityShadowDistance, 8..192, 8, IntSetting.BLOCKS, lowEndDefault = 32),

        BooleanSetting("entityShadows.enabled", ENTITY_SHADOWS, VibrancySettings::entityShadowsEnabled),
        BooleanSetting("entityShadows.blockEntityShadows", ENTITY_SHADOWS, VibrancySettings::blockEntityShadowsEnabled, lowEndDefault = false),
        BooleanSetting("entityShadows.hideVanillaShadows", ENTITY_SHADOWS, VibrancySettings::hideVanillaEntityShadows),
        IntSetting("entityShadows.distance", ENTITY_SHADOWS, VibrancySettings::entityShadowDistance, 8..128, 8, IntSetting.BLOCKS, lowEndDefault = 24),
        IntSetting("entityShadows.maxLights", ENTITY_SHADOWS, VibrancySettings::maxEntityShadowLights, 1..100, lowEndDefault = 8),

        BooleanSetting(
            "rayTracing.enabled",
            RAY_TRACING,
            VibrancySettings::hardwareRayTracing,
            unavailableReason = HardwareRayTracing::unavailableReason,
            notice = HardwareRayTracing::notice
        ),
        IntSetting(
            "rayTracing.maxLights",
            RAY_TRACING,
            VibrancySettings::maxRayTracedLights,
            8..400,
            8,
            lowEndDefault = 8,
            unavailableReason = HardwareRayTracing::unavailableReason
        ),
        IntSetting(
            "rayTracing.distance",
            RAY_TRACING,
            VibrancySettings::rayTracedLightDistance,
            8..256,
            8,
            IntSetting.BLOCKS,
            lowEndDefault = 24,
            unavailableReason = HardwareRayTracing::unavailableReason
        ),
        BooleanSetting(
            "rayTracing.onlyShadowEdges",
            RAY_TRACING,
            VibrancySettings::raysOnlyAtShadowEdges,
            unavailableReason = HardwareRayTracing::unavailableReason
        ),
        ChoiceSetting.ofEnum("rayTracing.entityShadowMethod", RAY_TRACING, VibrancySettings::entityShadowMethod) {
            Component.translatable("config.vibrancy.unavailable.later_version")
        }
    )
}
