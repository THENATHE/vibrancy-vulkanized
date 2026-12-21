package net.typho.vibrancy

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mojang.logging.LogUtils
import net.minecraft.resources.FileToIdConverter
import net.minecraft.resources.Identifier
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.server.packs.resources.ResourceManagerReloadListener
import net.typho.vibrancy.util.JsonInheritance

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

        JsonInheritance.resolve(stacks.filterValues { it.isNotEmpty() }) { id, e ->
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
