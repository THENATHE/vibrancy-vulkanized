package com.thenathe.vibrancyvulkanized.surface

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mojang.logging.LogUtils
import net.minecraft.resources.FileToIdConverter
import net.minecraft.resources.Identifier
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.server.packs.resources.ResourceManagerReloadListener

/**
 * Reads `rtx/surface/<block>.json`, where a resource pack can say what a block's surface is like if [SurfaceMaterial.of] gets
 * it wrong. Both `roughness` and `relief` can be left out.
 */
object SurfaceFiles : ResourceManagerReloadListener {
    private val LOGGER = LogUtils.getLogger()
    private val lister = FileToIdConverter.json("rtx/surface")

    data class Change(val roughness: Float?, val relief: Float?) {
        fun apply(material: SurfaceMaterial) = SurfaceMaterial(roughness ?: material.roughness, relief ?: material.relief)
    }

    @Volatile
    var changes: Map<Identifier, Change> = mapOf()
        private set

    fun parse(json: JsonObject) = Change(
        json.get("roughness")?.asFloat?.coerceIn(0f, 1f),
        json.get("relief")?.asFloat?.coerceIn(-2f, 2f)
    )

    override fun onResourceManagerReload(manager: ResourceManager) {
        val loaded = mutableMapOf<Identifier, Change>()

        for ((file, resource) in lister.listMatchingResources(manager)) {
            try {
                loaded[lister.fileToId(file)] = parse(resource.openAsReader().use { JsonParser.parseReader(it) }.asJsonObject)
            } catch (e: Exception) {
                LOGGER.error("(Vibrancy) Skipping surface {} from {}", file, resource.sourcePackId(), e)
            }
        }

        changes = loaded
    }
}
