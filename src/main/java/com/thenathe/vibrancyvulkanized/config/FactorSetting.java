package com.thenathe.vibrancyvulkanized.config;

import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** A factor shown as a percentage, where zero means off. */
public final class FactorSetting extends NumberSetting<Float> {
    private static final float DEFAULT_STEP = 0.05f;

    public FactorSetting(String id, SettingCategory category, float min, float max, Supplier<Float> getter, Consumer<Float> setter) {
        this(id, category, min, max, DEFAULT_STEP, getter, setter);
    }

    public FactorSetting(String id, SettingCategory category, float min, float max, float step, Supplier<Float> getter, Consumer<Float> setter) {
        super(id, category, min, max, step, getter, setter);
    }

    // whole percents, so that steps don't add up rounding errors in the file
    @Override
    protected Float convert(double value) {
        return Math.round(value * 100) / 100f;
    }

    @Override
    public Component describe(Float value) {
        return value == 0f ? CommonComponents.OPTION_OFF : Component.literal(Math.round(value * 100) + "%");
    }
}
