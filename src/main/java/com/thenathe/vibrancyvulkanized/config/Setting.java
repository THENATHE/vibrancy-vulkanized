package com.thenathe.vibrancyvulkanized.config;

import com.google.gson.JsonElement;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * Describes one field of {@link com.thenathe.vibrancyvulkanized.VibrancySettings}.
 *
 * <p>The id is the key in the config file and must never change. It also names the translations: {@code config.vibrancy.<id>}
 * and, if there is one, {@code config.vibrancy.<id>.tooltip}. Everything before its last dot is the section on the page.
 *
 * <p>What most settings don't need is added with the methods that return the setting, before it is used anywhere.
 */
public abstract sealed class Setting<T> permits BooleanSetting, NumberSetting, ChoiceSetting {
    public static final String KEY_PREFIX = "config.vibrancy.";

    private final String id;
    private final SettingCategory category;
    private final Supplier<T> getter;
    private final Consumer<T> setter;
    private final T defaultValue;

    private @Nullable T lowEndDefault;
    private SettingReload reload = SettingReload.NONE;
    private Supplier<@Nullable Component> unavailableReason = () -> null;

    protected Setting(String id, SettingCategory category, Supplier<T> getter, Consumer<T> setter) {
        this.id = id;
        this.category = category;
        this.getter = getter;
        this.setter = setter;
        defaultValue = getter.get();
    }

    /** Replaces the default on slow devices. */
    public Setting<T> withLowEndDefault(T value) {
        lowEndDefault = value;
        return this;
    }

    public Setting<T> withReload(SettingReload reload) {
        this.reload = reload;
        return this;
    }

    /** {@code reason} says why the setting can't be used on this device, or returns null if it can. */
    public Setting<T> withUnavailableReason(Supplier<@Nullable Component> reason) {
        unavailableReason = reason;
        return this;
    }

    public String getId() {
        return id;
    }

    public SettingCategory getCategory() {
        return category;
    }

    /** The value the field starts out with. */
    public T getDefault() {
        return defaultValue;
    }

    public @Nullable T getLowEndDefault() {
        return lowEndDefault;
    }

    public SettingReload getReload() {
        return reload;
    }

    public @Nullable Component unavailableReason() {
        return unavailableReason.get();
    }

    public Component getLabel() {
        return Component.translatable(KEY_PREFIX + id);
    }

    public @Nullable Component getTooltip() {
        String key = KEY_PREFIX + id + ".tooltip";
        return Language.getInstance().has(key) ? Component.translatable(key) : null;
    }

    /** The tooltip with something added that is only true at the moment. */
    protected static @Nullable Component appendNotice(@Nullable Component tooltip, @Nullable Component notice) {
        if (tooltip == null || notice == null) {
            return tooltip == null ? notice : tooltip;
        }

        return tooltip.copy().append("\n\n").append(notice);
    }

    public String getSection() {
        int end = id.lastIndexOf('.');
        return end < 0 ? id : id.substring(0, end);
    }

    public void set(T value) {
        setter.accept(value);
    }

    public T get() {
        return getter.get();
    }

    /** Returns null if {@code json} isn't a value for this setting. Numbers out of range are moved to its nearest end. */
    public abstract @Nullable T parse(JsonElement json);

    public abstract JsonElement toJson(T value);

    public abstract Component describe(T value);
}
