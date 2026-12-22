package com.thenathe.vibrancyvulkanized.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * The config file and what is in it.
 *
 * <p>Only values that were chosen are written, so a better default in a later version reaches everyone who never touched
 * that setting. Whatever isn't understood stays in the file as it is: keys of other versions, and values of the wrong kind
 * until the setting is changed.
 */
public final class SettingsStore {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Path path;
    private final List<Setting<?>> settings;

    private JsonObject chosen = new JsonObject();
    private boolean isUnreadable;
    private boolean isLowEnd;

    public SettingsStore(Path path, List<Setting<?>> settings) {
        this.path = path;
        this.settings = settings;
    }

    public List<Setting<?>> getSettings() {
        return settings;
    }

    public boolean isLowEnd() {
        return isLowEnd;
    }

    /** Slow devices have other defaults. */
    public void setLowEnd(boolean isLowEnd) {
        this.isLowEnd = isLowEnd;
        apply();
    }

    public void load() {
        chosen = new JsonObject();
        isUnreadable = false;

        if (Files.exists(path)) {
            try (var reader = Files.newBufferedReader(path)) {
                chosen = JsonParser.parseReader(reader).getAsJsonObject();
            } catch (Exception e) {
                LOGGER.error("(Vibrancy) Can't read {}, using defaults. It will be kept under another name if settings are changed", path, e);
                isUnreadable = true;
            }
        }

        for (Setting<?> setting : settings) {
            JsonElement json = chosen.get(setting.getId());

            if (json != null && setting.parse(json) == null) {
                LOGGER.warn("(Vibrancy) Using the default for {}, {} is not a possible value", setting.getId(), json);
            }
        }

        apply();
    }

    public <T> T defaultOf(Setting<T> setting) {
        T lowEndDefault = setting.getLowEndDefault();
        return isLowEnd && lowEndDefault != null ? lowEndDefault : setting.getDefault();
    }

    /** Null if the default is used. */
    public <T> @Nullable T chosen(Setting<T> setting) {
        JsonElement json = chosen.get(setting.getId());
        return json == null ? null : setting.parse(json);
    }

    /** What is in effect. */
    public <T> T valueOf(Setting<T> setting) {
        T value = chosen(setting);
        return value == null ? defaultOf(setting) : value;
    }

    /** Puts everything into effect. */
    public void apply() {
        settings.forEach(this::apply);
    }

    private <T> void apply(Setting<T> setting) {
        setting.set(valueOf(setting));
    }

    /** Changes settings and saves them, null goes back to the default. */
    public void update(Map<Setting<?>, @Nullable JsonElement> changes) {
        changes.forEach((setting, json) -> {
            if (json == null) {
                chosen.remove(setting.getId());
            } else {
                chosen.add(setting.getId(), json);
            }
        });

        apply();
        save();
    }

    private void save() {
        try {
            Files.createDirectories(path.getParent());

            if (isUnreadable) {
                Files.move(path, unusedBackupPath());
                isUnreadable = false;
            }

            // a crash while writing must not leave half a file behind
            Path written = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(written, GSON.toJson(chosen));

            try {
                Files.move(written, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException _) {
                Files.move(written, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            LOGGER.error("(Vibrancy) Can't save {}, the settings only last until the game is closed", path, e);
        }
    }

    private Path unusedBackupPath() {
        int number = 1;
        Path backup;

        do {
            backup = path.resolveSibling(path.getFileName() + ".broken-" + number++);
        } while (Files.exists(backup));

        return backup;
    }
}
