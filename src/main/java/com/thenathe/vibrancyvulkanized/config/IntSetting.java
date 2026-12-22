package com.thenathe.vibrancyvulkanized.config;

import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

public final class IntSetting extends NumberSetting<Integer> {
    public static final String BLOCKS = "config.vibrancy.unit.blocks";

    private final @Nullable String unit;

    public IntSetting(String id, SettingCategory category, int min, int max, int step, Supplier<Integer> getter, Consumer<Integer> setter) {
        this(id, category, min, max, step, null, getter, setter);
    }

    /** {@code unit} is a translation key that puts a unit behind the number. */
    public IntSetting(
            String id,
            SettingCategory category,
            int min,
            int max,
            int step,
            @Nullable String unit,
            Supplier<Integer> getter,
            Consumer<Integer> setter
    ) {
        super(id, category, min, max, step, getter, setter);
        this.unit = unit;
    }

    @Override
    protected Integer convert(double value) {
        return (int) Math.round(value);
    }

    @Override
    public Component describe(Integer value) {
        return unit == null ? Component.literal(value.toString()) : Component.translatable(unit, value);
    }
}
