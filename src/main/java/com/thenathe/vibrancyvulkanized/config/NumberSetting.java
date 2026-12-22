package com.thenathe.vibrancyvulkanized.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** A number with a slider. */
public abstract sealed class NumberSetting<T extends Number> extends Setting<T> permits IntSetting, FactorSetting {
    private final double min;
    private final double max;
    private final double step;
    private final int steps;

    protected NumberSetting(String id, SettingCategory category, T min, T max, T step, Supplier<T> getter, Consumer<T> setter) {
        super(id, category, getter, setter);
        this.min = min.doubleValue();
        this.max = max.doubleValue();
        this.step = step.doubleValue();
        steps = (int) Math.round((this.max - this.min) / this.step);
    }

    /** How many steps there are from one end of the slider to the other. */
    public int getSteps() {
        return steps;
    }

    protected abstract T convert(double value);

    public T atStep(int index) {
        return convert(min + Math.clamp(index, 0, steps) * step);
    }

    public int toStep(T value) {
        return Math.clamp(Math.round((value.doubleValue() - min) / step), 0, steps);
    }

    @Override
    public @Nullable T parse(JsonElement json) {
        if (!(json instanceof JsonPrimitive primitive) || !primitive.isNumber()) {
            return null;
        }

        double number = primitive.getAsDouble();
        return Double.isFinite(number) ? convert(Math.clamp(number, min, max)) : null;
    }

    @Override
    public JsonElement toJson(T value) {
        return new JsonPrimitive(value);
    }
}
