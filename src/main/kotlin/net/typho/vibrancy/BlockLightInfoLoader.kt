package net.typho.vibrancy

import com.google.gson.JsonPrimitive
import com.mojang.logging.LogUtils
import com.thenathe.vibrancyvulkanized.resources.BlockLightFiles
import net.minecraft.client.Minecraft
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.resources.Identifier
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.server.packs.resources.ResourceManagerReloadListener
import net.minecraft.tags.TagKey
import net.minecraft.world.level.block.state.BlockState
import net.typho.vibrancy.util.JsonInheritance

object BlockLightInfoLoader : ResourceManagerReloadListener {
    private val LOGGER = LogUtils.getLogger()

    @JvmField
    val registry = mutableMapOf<Identifier, BlockLightType>()
    private var files = BlockLightFiles.EMPTY

    init {
        registry[BlockLightType.Raytraced.id] = BlockLightType.Raytraced
        registry[BlockLightType.Subtle.id] = BlockLightType.Subtle
    }

    override fun onResourceManagerReload(manager: ResourceManager) {
        files = BlockLightFiles.read(manager)
        load()
    }

    /** Tags belong to the world, so files for them can only be used once one is joined. */
    fun onTagsLoaded() {
        if (!files.usesTags) {
            return
        }

        val raytraced = BlockLightType.Raytraced.registry
        val subtle = BlockLightType.Subtle.registry
        load()

        if (!isSame(raytraced, BlockLightType.Raytraced.registry) || !isSame(subtle, BlockLightType.Subtle.registry)) {
            val minecraft = Minecraft.getInstance()

            if (minecraft.level != null) {
                minecraft.levelExtractor.allChanged()
            }
        }
    }

    // the maps themselves would compare their values by identity
    private fun <T> isSame(before: Map<BlockState, T>, after: Map<BlockState, T>) =
        before.size == after.size && before.all { (state, info) -> after[state] == info }

    private fun blocksInTag(tag: Identifier): List<Identifier> =
        BuiltInRegistries.BLOCK.getTagOrEmpty(TagKey.create(Registries.BLOCK, tag)).mapNotNull { it.unwrapKey().orElse(null)?.identifier() }

    private fun load() {
        registry.values.forEach { it.beginLoading() }

        JsonInheritance.resolve(files.stacks(::blocksInTag)) { id, e ->
            LOGGER.error("(Vibrancy) Skipping block light {}", id, e)
        }.forEach { (id, json) ->
            // data for other mods is there whether they are installed or not
            if (!BuiltInRegistries.BLOCK.containsKey(id) || json.get("enabled") == JsonPrimitive(false)) {
                return@forEach
            }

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
