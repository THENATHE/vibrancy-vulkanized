package com.thenathe.vibrancyvulkanized.config;

import com.google.gson.JsonElement;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Changes that haven't been confirmed yet. */
public final class SettingsDraft {
    private final SettingsStore store;
    /** Null for those that go back to their default. */
    private final Map<Setting<?>, @Nullable JsonElement> changes = new LinkedHashMap<>();

    public SettingsDraft(SettingsStore store) {
        this.store = store;
    }

    public Set<Setting<?>> getChangedSettings() {
        return changes.keySet();
    }

    public <T> T get(Setting<T> setting) {
        if (!changes.containsKey(setting)) {
            return store.valueOf(setting);
        }

        JsonElement json = changes.get(setting);
        T value = json == null ? null : setting.parse(json);
        return value == null ? store.defaultOf(setting) : value;
    }

    public <T> void set(Setting<T> setting, T value) {
        changes.put(setting, setting.toJson(value));
    }

    public void reset(Setting<?> setting) {
        changes.put(setting, null);
    }

    public <T> boolean isDefault(Setting<T> setting) {
        return get(setting).equals(store.defaultOf(setting));
    }

    /** Saves everything and returns what has to be loaded again. */
    public SettingReload commit() {
        var before = new HashMap<Setting<?>, Object>();

        for (Setting<?> setting : changes.keySet()) {
            before.put(setting, setting.get());
        }

        store.update(changes);
        changes.clear();

        SettingReload reload = SettingReload.NONE;

        for (var entry : before.entrySet()) {
            Setting<?> setting = entry.getKey();

            if (!setting.get().equals(entry.getValue()) && setting.getReload().compareTo(reload) > 0) {
                reload = setting.getReload();
            }
        }

        return reload;
    }
}
