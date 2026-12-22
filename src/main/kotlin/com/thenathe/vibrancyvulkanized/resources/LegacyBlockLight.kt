package com.thenathe.vibrancyvulkanized.resources

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import net.typho.vibrancy.storage.RaytracedLight

/** Turns a block light written for 4.3.8 into the format of v6. */
object LegacyBlockLight {
    private const val RAYTRACED = "vibrancy:raytraced"
    private const val SUBTLE = "vibrancy:subtle"

    /** Fields of subtle lights that this renderer has no use for. */
    private val unusedBySubtle = listOf("shape", "offset")

    fun convert(legacy: JsonObject): JsonObject {
        val json = legacy.deepCopy()

        // 4.3.8 had no parents and would not have looked at one
        json.remove("parent")

        when (json.get("type")?.asString) {
            "vibrancy:raytraced_point", RAYTRACED -> {
                json.addProperty("type", RAYTRACED)
                json.limit("radius", 0f, RaytracedLight.MAX_LIGHT_RADIUS.toFloat())
                json.limit("offset", 0f, 1f)
            }

            SUBTLE -> {
                unusedBySubtle.forEach { json.remove(it) }
                json.limit("brightness", 0f, 1f)
                json.limit("flicker", 0f, 1f)
            }
        }

        return json
    }

    /** 4.3.8 accepted any number. Applies to a plain value as well as to one that depends on the block state. */
    private fun JsonObject.limit(field: String, min: Float, max: Float) {
        fun limited(value: JsonElement): JsonElement = when {
            value is JsonPrimitive && value.isNumber -> JsonPrimitive(value.asFloat.coerceIn(min, max))
            value is JsonArray -> JsonArray().also { array -> value.forEach { array.add(limited(it)) } }
            else -> value
        }

        val value = get(field) ?: return

        if (value !is JsonObject) {
            add(field, limited(value))
            return
        }

        value.get("default")?.let { value.add("default", limited(it)) }
        (value.get("entries") as? JsonArray)?.forEach { entry ->
            if (entry is JsonObject) {
                entry.get("value")?.let { entry.add("value", limited(it)) }
            }
        }
    }
}
