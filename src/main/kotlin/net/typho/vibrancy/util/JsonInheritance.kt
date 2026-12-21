package net.typho.vibrancy.util

import com.google.gson.JsonObject
import net.minecraft.resources.Identifier

/** Resource files that can be spread over several packs and build on a parent. */
object JsonInheritance {
    /** Values from [other] replace the ones here, objects are merged. */
    fun JsonObject.mergeFrom(other: JsonObject) {
        for ((key, value) in other.asMap()) {
            val current = get(key)

            if (value is JsonObject && current is JsonObject) {
                current.mergeFrom(value)
            } else {
                add(key, value.deepCopy())
            }
        }
    }

    /**
     * Combines the files each entry consists of, one per resource pack with the topmost pack last. A file with a parent
     * starts out as that parent and overrides parts of it. Entries that can't be resolved are passed to [onError] instead.
     */
    fun resolve(stacks: Map<Identifier, List<JsonObject>>, onError: (Identifier, Exception) -> Unit): Map<Identifier, JsonObject> {
        val resolved = mutableMapOf<Identifier, JsonObject>()
        val resolving = mutableSetOf<Identifier>()

        fun resolveOne(id: Identifier): JsonObject {
            resolved[id]?.let { return it }

            val stack = stacks[id] ?: throw NoSuchElementException("$id does not exist")
            check(resolving.add(id)) { "$id is its own parent" }

            try {
                val result = JsonObject()

                for (json in stack) {
                    json.get("parent")?.let { result.mergeFrom(resolveOne(Identifier.parse(it.asString))) }
                    result.mergeFrom(json)
                }

                result.remove("parent")
                resolved[id] = result
                return result
            } finally {
                resolving.remove(id)
            }
        }

        for (id in stacks.keys) {
            try {
                resolveOne(id)
            } catch (e: Exception) {
                onError(id, e)
            }
        }

        return resolved
    }
}
