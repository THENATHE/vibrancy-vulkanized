package com.thenathe.vibrancyvulkanized.config

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mojang.logging.LogUtils
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * The config file and what is in it.
 *
 * Only values that were chosen are written, so a better default in a later version reaches everyone who never touched
 * that setting. Whatever isn't understood stays in the file as it is: keys of other versions, and values of the wrong kind
 * until the setting is changed.
 */
class SettingsStore(private val path: Path, val settings: List<Setting<*>>) {
    private var chosen = JsonObject()
    private var isUnreadable = false

    /** Slow devices have other defaults. */
    var isLowEnd = false
        set(value) {
            field = value
            apply()
        }

    fun load() {
        chosen = JsonObject()
        isUnreadable = false

        if (Files.exists(path)) {
            try {
                chosen = Files.newBufferedReader(path).use { JsonParser.parseReader(it) }.asJsonObject
            } catch (e: Exception) {
                LOGGER.error("(Vibrancy) Can't read {}, using defaults. It will be kept under another name if settings are changed", path, e)
                isUnreadable = true
            }
        }

        for (setting in settings) {
            val json = chosen.get(setting.id) ?: continue

            if (setting.parse(json) == null) {
                LOGGER.warn("(Vibrancy) Using the default for {}, {} is not a possible value", setting.id, json)
            }
        }

        apply()
    }

    fun <T : Any> default(setting: Setting<T>): T = if (isLowEnd) setting.lowEndDefault ?: setting.default else setting.default

    /** Null if the default is used. */
    fun <T : Any> chosen(setting: Setting<T>): T? = chosen.get(setting.id)?.let { setting.parse(it) }

    /** Puts everything into effect. */
    fun apply() = settings.forEach { apply(it) }

    private fun <T : Any> apply(setting: Setting<T>) = setting.set(chosen(setting) ?: default(setting))

    /** Changes settings and saves them, null goes back to the default. */
    fun update(changes: Map<Setting<*>, JsonElement?>) {
        for ((setting, json) in changes) {
            if (json == null) {
                chosen.remove(setting.id)
            } else {
                chosen.add(setting.id, json)
            }
        }

        apply()
        save()
    }

    private fun save() {
        try {
            Files.createDirectories(path.parent)

            if (isUnreadable) {
                Files.move(path, unusedBackupPath())
                isUnreadable = false
            }

            // a crash while writing must not leave half a file behind
            val written = path.resolveSibling("${path.fileName}.tmp")
            Files.writeString(written, GSON.toJson(chosen))

            try {
                Files.move(written, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(written, path, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: IOException) {
            LOGGER.error("(Vibrancy) Can't save {}, the settings only last until the game is closed", path, e)
        }
    }

    private fun unusedBackupPath() = generateSequence(1) { it + 1 }
        .map { path.resolveSibling("${path.fileName}.broken-$it") }
        .first { !Files.exists(it) }

    companion object {
        private val LOGGER = LogUtils.getLogger()
        private val GSON = GsonBuilder().setPrettyPrinting().create()
    }
}

/** Changes that haven't been confirmed yet. */
class SettingsDraft(private val store: SettingsStore) {
    private val changes = LinkedHashMap<Setting<*>, JsonElement?>()

    val changedSettings: Set<Setting<*>>
        get() = changes.keys

    operator fun <T : Any> get(setting: Setting<T>): T =
        if (setting in changes) {
            changes[setting]?.let { setting.parse(it) } ?: store.default(setting)
        } else {
            store.chosen(setting) ?: store.default(setting)
        }

    operator fun <T : Any> set(setting: Setting<T>, value: T) {
        changes[setting] = setting.toJson(value)
    }

    fun reset(setting: Setting<*>) {
        changes[setting] = null
    }

    fun <T : Any> isDefault(setting: Setting<T>) = get(setting) == store.default(setting)

    /** Saves everything and returns what has to be loaded again. */
    fun commit(): SettingReload {
        val before = changes.keys.associateWith { it.get() }

        store.update(changes)
        changes.clear()
        return before.filter { (setting, value) -> setting.get() != value }.keys.maxOfOrNull { it.reload } ?: SettingReload.NONE
    }
}
