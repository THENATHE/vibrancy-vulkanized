package net.typho.vibrancy

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mojang.logging.LogUtils
import net.minecraft.resources.FileToIdConverter
import net.minecraft.resources.Identifier
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.server.packs.resources.ResourceManagerReloadListener

object BlockLightInfoLoader : ResourceManagerReloadListener {
    private val LOGGER = LogUtils.getLogger()

    @JvmField
    val lister = FileToIdConverter.json("rtx/block_light")
    @JvmField
    val registry = mutableMapOf<Identifier, BlockLightType>()

    init {
        registry[BlockLightType.Raytraced.id] = BlockLightType.Raytraced
        registry[BlockLightType.Subtle.id] = BlockLightType.Subtle
    }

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
     * Combines the files each light consists of, one per resource pack with the topmost pack last. A file with a parent
     * starts out as that parent and overrides parts of it. Lights that can't be resolved are passed to [onError] instead.
     */
    fun resolveParents(stacks: Map<Identifier, List<JsonObject>>, onError: (Identifier, Exception) -> Unit): Map<Identifier, JsonObject> {
        val resolved = mutableMapOf<Identifier, JsonObject>()
        val resolving = mutableSetOf<Identifier>()

        fun resolve(id: Identifier): JsonObject {
            resolved[id]?.let { return it }

            val stack = stacks[id] ?: throw NoSuchElementException("Block light $id does not exist")
            check(resolving.add(id)) { "Block light $id is its own parent" }

            try {
                val result = JsonObject()

                for (json in stack) {
                    json.get("parent")?.let { result.mergeFrom(resolve(Identifier.parse(it.asString))) }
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
                resolve(id)
            } catch (e: Exception) {
                onError(id, e)
            }
        }

        return resolved
    }

    override fun onResourceManagerReload(manager: ResourceManager) {
        val stacks = mutableMapOf<Identifier, List<JsonObject>>()

        for ((file, stack) in lister.listMatchingResourceStacks(manager)) {
            stacks[lister.fileToId(file)] = stack.mapNotNull { resource ->
                try {
                    resource.openAsReader().use { JsonParser.parseReader(it).asJsonObject }
                } catch (e: Exception) {
                    LOGGER.error("(Vibrancy) Skipping {} from {}", file, resource.sourcePackId(), e)
                    null
                }
            }
        }

        registry.values.forEach { it.beginLoading() }

        resolveParents(stacks.filterValues { it.isNotEmpty() }) { id, e ->
            LOGGER.error("(Vibrancy) Skipping block light {}", id, e)
        }.forEach { (id, json) ->
            try {
                val typeId = json.remove("type")?.let { Identifier.parse(it.asString) } ?: BlockLightType.Raytraced.id
                val type = registry[typeId] ?: throw NoSuchElementException("Block light type $typeId does not exist")
                type.load(id, json)

                if (!json.isEmpty) {
                    LOGGER.warn("(Vibrancy) Extra fields in block light {}: {}", id, json.keySet())
                }
            } catch (e: Exception) {
                LOGGER.error("(Vibrancy) Skipping block light {}", id, e)
            }
        }

        registry.values.forEach { it.finishLoading() }
    }
}
