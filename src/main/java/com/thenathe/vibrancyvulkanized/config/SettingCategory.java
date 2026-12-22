package com.thenathe.vibrancyvulkanized.config;

import net.minecraft.network.chat.Component;

/** A page of the config screen. */
public enum SettingCategory {
    GENERAL("general"),
    BLOCK_LIGHTS("blockLights"),
    SKY_LIGHTS("skyLights"),
    ENTITY_SHADOWS("entityShadows"),
    RAY_TRACING("rayTracing");

    private final String key;

    SettingCategory(String key) {
        this.key = key;
    }

    public String getKey() {
        return key;
    }

    public Component getLabel() {
        return Component.translatable(Setting.KEY_PREFIX + key);
    }
}
