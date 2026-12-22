package com.thenathe.vibrancyvulkanized.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

public final class BooleanSetting extends Setting<Boolean> {
    private Supplier<@Nullable Component> notice = () -> null;

    public BooleanSetting(String id, SettingCategory category, Supplier<Boolean> getter, Consumer<Boolean> setter) {
        super(id, category, getter, setter);
    }

    /** Added to the tooltip while it returns something. */
    public BooleanSetting withNotice(Supplier<@Nullable Component> notice) {
        this.notice = notice;
        return this;
    }

    @Override
    public @Nullable Component getTooltip() {
        return appendNotice(super.getTooltip(), notice.get());
    }

    @Override
    public @Nullable Boolean parse(JsonElement json) {
        if (json instanceof JsonPrimitive primitive && primitive.isBoolean()) {
            return primitive.getAsBoolean();
        }

        return null;
    }

    @Override
    public JsonElement toJson(Boolean value) {
        return new JsonPrimitive(value);
    }

    @Override
    public Component describe(Boolean value) {
        return value ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF;
    }
}
