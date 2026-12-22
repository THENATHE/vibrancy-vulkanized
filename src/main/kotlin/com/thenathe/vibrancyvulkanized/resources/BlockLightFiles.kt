package com.thenathe.vibrancyvulkanized.resources

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mojang.logging.LogUtils
import net.minecraft.resources.FileToIdConverter
import net.minecraft.resources.Identifier
import net.minecraft.server.packs.resources.ResourceManager

/**
 * The block light files of all resource packs, in both formats:
 *
 * - `rtx/block_light/<block>.json`, the format of v6. Files for the same block are merged.
 * - `rtx/block_lights/by_block/<block>.json` and `rtx/block_lights/by_block_tag/<tag>.json`, the format of 4.3.8. A file
 *   replaces everything below it.
 *
 * A higher pack wins over a lower one. In the same pack a file for a block wins over one for a tag, and v6 over 4.3.8.
 */
class BlockLightFiles private constructor(private val files: List<File>) {
    private class File(val format: Format, val id: Identifier, val pack: Int, val json: JsonObject)

    /** Within a pack, later ones win. */
    private enum class Format(directory: String) {
        LEGACY_TAG("rtx/block_lights/by_block_tag"),
        LEGACY_BLOCK("rtx/block_lights/by_block"),
        BLOCK("rtx/block_light");

        val lister: FileToIdConverter = FileToIdConverter.json(directory)
    }

    val usesTags: Boolean
        get() = files.any { it.format == Format.LEGACY_TAG }

    /** What applies to each block, with the topmost file last. [blocksInTag] is empty for tags that aren't known (yet). */
    fun stacks(blocksInTag: (Identifier) -> Collection<Identifier>): Map<Identifier, List<JsonObject>> {
        val stacks = mutableMapOf<Identifier, MutableList<JsonObject>>()

        for (file in files) {
            val blocks = if (file.format == Format.LEGACY_TAG) blocksInTag(file.id) else listOf(file.id)

            for (block in blocks) {
                val stack = stacks.getOrPut(block) { mutableListOf() }

                if (file.format != Format.BLOCK) {
                    stack.clear()
                }

                stack.add(file.json)
            }
        }

        return stacks
    }

    companion object {
        private val LOGGER = LogUtils.getLogger()

        val EMPTY = BlockLightFiles(listOf())

        /** Files that aren't valid JSON are logged and left out. */
        fun read(manager: ResourceManager): BlockLightFiles {
            val packs = manager.listPacks().map { it.packId() }.toList()
            val files = mutableListOf<File>()

            for (format in Format.entries) {
                for ((path, stack) in format.lister.listMatchingResourceStacks(manager)) {
                    for (resource in stack) {
                        try {
                            val json = resource.openAsReader().use { JsonParser.parseReader(it).asJsonObject }

                            files.add(File(
                                format,
                                format.lister.fileToId(path),
                                packs.indexOf(resource.sourcePackId()),
                                if (format == Format.BLOCK) json else LegacyBlockLight.convert(json)
                            ))
                        } catch (e: Exception) {
                            LOGGER.error("(Vibrancy) Skipping {} from {}", path, resource.sourcePackId(), e)
                        }
                    }
                }
            }

            return BlockLightFiles(files.sortedWith(compareBy({ it.pack }, { it.format })))
        }
    }
}
