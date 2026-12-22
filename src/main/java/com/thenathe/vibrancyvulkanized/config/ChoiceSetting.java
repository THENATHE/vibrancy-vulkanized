package com.thenathe.vibrancyvulkanized.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/** One of a few values. */
public final class ChoiceSetting<T> extends Setting<T> {
    private final List<T> values;
    private final Function<T, JsonPrimitive> write;
    private final Function<T, Component> describeValue;

    private Supplier<@Nullable Component> notice = () -> null;
    private Predicate<T> isUnavailable = value -> false;

    public ChoiceSetting(
            String id,
            SettingCategory category,
            List<T> values,
            Function<T, JsonPrimitive> write,
            Function<T, Component> describeValue,
            Supplier<T> getter,
            Consumer<T> setter
    ) {
        super(id, category, getter, setter);
        this.values = values;
        this.write = write;
        this.describeValue = describeValue;
    }

    /** Written in lower case, and translated by {@code config.vibrancy.<id>.<name>}. */
    public static <E extends Enum<E>> ChoiceSetting<E> ofEnum(String id, SettingCategory category, Class<E> type, Supplier<E> getter, Consumer<E> setter) {
        return new ChoiceSetting<>(
                id,
                category,
                List.of(type.getEnumConstants()),
                value -> new JsonPrimitive(nameOf(value)),
                value -> Component.translatable(KEY_PREFIX + id + "." + nameOf(value)),
                getter,
                setter
        );
    }

    private static String nameOf(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    /** Added to the tooltip while it returns something. */
    public ChoiceSetting<T> withNotice(Supplier<@Nullable Component> notice) {
        this.notice = notice;
        return this;
    }

    /** Whether a single value can't be used on this device. It can still be chosen. */
    public ChoiceSetting<T> withUnavailableValues(Predicate<T> isUnavailable) {
        this.isUnavailable = isUnavailable;
        return this;
    }

    public List<T> getValues() {
        return values;
    }

    @Override
    public @Nullable Component getTooltip() {
        return appendNotice(super.getTooltip(), notice.get());
    }

    @Override
    public @Nullable T parse(JsonElement json) {
        for (T value : values) {
            if (write.apply(value).equals(json)) {
                return value;
            }
        }

        return null;
    }

    @Override
    public JsonElement toJson(T value) {
        return write.apply(value);
    }

    @Override
    public Component describe(T value) {
        Component description = describeValue.apply(value);
        return isUnavailable.test(value) ? Component.translatable("config.vibrancy.unavailable.choice", description) : description;
    }
}
