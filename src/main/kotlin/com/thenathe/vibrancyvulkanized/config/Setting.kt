package com.thenathe.vibrancyvulkanized.config

import com.google.gson.JsonElement
import com.google.gson.JsonPrimitive
import net.minecraft.locale.Language
import net.minecraft.network.chat.CommonComponents
import net.minecraft.network.chat.Component
import kotlin.math.roundToInt
import kotlin.reflect.KMutableProperty0

/** A page of the config screen. */
enum class SettingCategory(val key: String) {
    GENERAL("general"),
    BLOCK_LIGHTS("blockLights"),
    SKY_LIGHTS("skyLights"),
    ENTITY_SHADOWS("entityShadows"),
    RAY_TRACING("rayTracing");

    val label: Component
        get() = Component.translatable("${Setting.KEY_PREFIX}$key")
}

/** What has to be loaded again before a changed setting shows. */
enum class SettingReload {
    NONE,
    /** Meshes of all chunks. */
    CHUNKS,
    /** Textures, shaders and light data, and with them the chunks. */
    RESOURCES
}

/**
 * Describes one field of [com.thenathe.vibrancyvulkanized.VibrancySettings].
 *
 * The [id] is the key in the config file and must never change. It also names the translations: `config.vibrancy.<id>`
 * and, if there is one, `config.vibrancy.<id>.tooltip`. Everything before its last dot is the section on the page.
 */
sealed class Setting<T : Any>(
    val id: String,
    val category: SettingCategory,
    private val property: KMutableProperty0<T>,
    /** Replaces the default on slow devices. */
    val lowEndDefault: T?,
    val reload: SettingReload,
    /** Says why the setting can't be used on this device, or returns null if it can. */
    val unavailableReason: () -> Component?
) {
    /** The value the field starts out with. */
    val default: T = property.get()

    val label: Component
        get() = Component.translatable("$KEY_PREFIX$id")

    open val tooltip: Component?
        get() = "$KEY_PREFIX$id.tooltip".let { if (Language.getInstance().has(it)) Component.translatable(it) else null }

    val section: String
        get() = id.substringBeforeLast('.')

    fun set(value: T) = property.set(value)

    fun get(): T = property.get()

    /** Returns null if [json] isn't a value for this setting. Numbers out of range are moved to its nearest end. */
    abstract fun parse(json: JsonElement): T?

    abstract fun toJson(value: T): JsonElement

    abstract fun describe(value: T): Component

    companion object {
        const val KEY_PREFIX = "config.vibrancy."
    }
}

class BooleanSetting(
    id: String,
    category: SettingCategory,
    property: KMutableProperty0<Boolean>,
    lowEndDefault: Boolean? = null,
    reload: SettingReload = SettingReload.NONE,
    unavailableReason: () -> Component? = { null },
    /** Added to the tooltip while it returns something. */
    private val notice: () -> Component? = { null }
) : Setting<Boolean>(id, category, property, lowEndDefault, reload, unavailableReason) {
    override val tooltip: Component?
        get() {
            val notice = notice() ?: return super.tooltip
            return super.tooltip?.copy()?.append("\n\n")?.append(notice) ?: notice
        }

    override fun parse(json: JsonElement) = (json as? JsonPrimitive)?.takeIf { it.isBoolean }?.asBoolean

    override fun toJson(value: Boolean) = JsonPrimitive(value)

    override fun describe(value: Boolean): Component = if (value) CommonComponents.OPTION_ON else CommonComponents.OPTION_OFF
}

/** A number with a slider. */
sealed class NumberSetting<T : Number>(
    id: String,
    category: SettingCategory,
    property: KMutableProperty0<T>,
    val min: T,
    val max: T,
    val step: T,
    lowEndDefault: T?,
    reload: SettingReload,
    unavailableReason: () -> Component?
) : Setting<T>(id, category, property, lowEndDefault, reload, unavailableReason) {
    val steps = ((max.toDouble() - min.toDouble()) / step.toDouble()).roundToInt()

    protected abstract fun convert(value: Double): T

    fun atStep(index: Int): T = convert(min.toDouble() + index.coerceIn(0, steps) * step.toDouble())

    fun toStep(value: T): Int = ((value.toDouble() - min.toDouble()) / step.toDouble()).roundToInt().coerceIn(0, steps)

    override fun parse(json: JsonElement): T? {
        val number = (json as? JsonPrimitive)?.takeIf { it.isNumber }?.asDouble ?: return null
        return if (number.isFinite()) convert(number.coerceIn(min.toDouble(), max.toDouble())) else null
    }

    override fun toJson(value: T) = JsonPrimitive(value)
}

class IntSetting(
    id: String,
    category: SettingCategory,
    property: KMutableProperty0<Int>,
    range: IntRange,
    step: Int = 1,
    /** Translation key that puts a unit behind the number. */
    private val unit: String? = null,
    lowEndDefault: Int? = null,
    reload: SettingReload = SettingReload.NONE,
    unavailableReason: () -> Component? = { null }
) : NumberSetting<Int>(id, category, property, range.first, range.last, step, lowEndDefault, reload, unavailableReason) {
    override fun convert(value: Double) = value.roundToInt()

    override fun describe(value: Int): Component =
        if (unit == null) Component.literal(value.toString()) else Component.translatable(unit, value)

    companion object {
        const val BLOCKS = "config.vibrancy.unit.blocks"
    }
}

/** A factor shown as a percentage, where zero means off. */
class FactorSetting(
    id: String,
    category: SettingCategory,
    property: KMutableProperty0<Float>,
    range: ClosedFloatingPointRange<Float>,
    step: Float = 0.05f,
    lowEndDefault: Float? = null,
    reload: SettingReload = SettingReload.NONE,
    unavailableReason: () -> Component? = { null }
) : NumberSetting<Float>(id, category, property, range.start, range.endInclusive, step, lowEndDefault, reload, unavailableReason) {
    // whole percents, so that steps don't add up rounding errors in the file
    override fun convert(value: Double) = (value * 100).roundToInt() / 100f

    override fun describe(value: Float): Component =
        if (value == 0f) CommonComponents.OPTION_OFF else Component.literal("${(value * 100).roundToInt()}%")
}

/** One of a few values. */
class ChoiceSetting<T : Any>(
    id: String,
    category: SettingCategory,
    property: KMutableProperty0<T>,
    val values: List<T>,
    private val write: (T) -> JsonPrimitive,
    private val describeValue: (T) -> Component,
    lowEndDefault: T? = null,
    reload: SettingReload = SettingReload.NONE,
    unavailableReason: () -> Component? = { null },
    /** Added to the tooltip while it returns something. */
    private val notice: () -> Component? = { null },
    /** Whether a single value can't be used on this device. It can still be chosen. */
    private val isUnavailable: (T) -> Boolean = { false }
) : Setting<T>(id, category, property, lowEndDefault, reload, unavailableReason) {
    override val tooltip: Component?
        get() {
            val notice = notice() ?: return super.tooltip
            return super.tooltip?.copy()?.append("\n\n")?.append(notice) ?: notice
        }

    override fun parse(json: JsonElement) = values.firstOrNull { write(it) == json }

    override fun toJson(value: T) = write(value)

    override fun describe(value: T): Component =
        if (isUnavailable(value)) Component.translatable("config.vibrancy.unavailable.choice", describeValue(value)) else describeValue(value)

    companion object {
        /** Written in lower case, and translated by `config.vibrancy.<id>.<name>`. */
        inline fun <reified E : Enum<E>> ofEnum(
            id: String,
            category: SettingCategory,
            property: KMutableProperty0<E>,
            lowEndDefault: E? = null,
            reload: SettingReload = SettingReload.NONE,
            noinline notice: () -> Component? = { null },
            noinline isUnavailable: (E) -> Boolean = { false },
            noinline unavailableReason: () -> Component? = { null }
        ) = ChoiceSetting(
            id,
            category,
            property,
            enumValues<E>().toList(),
            { JsonPrimitive(it.name.lowercase()) },
            { Component.translatable("${Setting.KEY_PREFIX}$id.${it.name.lowercase()}") },
            lowEndDefault,
            reload,
            unavailableReason,
            notice,
            isUnavailable
        )
    }
}
