package com.thenathe.vibrancyvulkanized.ambient

import com.mojang.logging.LogUtils
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier

/**
 * Whether terrain is drawn with Sodium's shader or with one that another mod put in its place. [AmbientTerrain] only knows how
 * to change Sodium's. Drawing with that instead would take the other mod's look away, so its two effects are off then.
 *
 * The config screen reads this too, so nothing here needs a graphics device.
 */
object TerrainShader {
    private val LOGGER = LogUtils.getLogger()

    val SODIUM: Identifier = Identifier.fromNamespaceAndPath("sodium", "blocks/block_layer_opaque")

    /** The id of the other mod, null if there is none. Only known once terrain was drawn. */
    var owner: String? = null
        private set

    private var reportedOwner: String? = null

    private val ownerName: String?
        get() = owner?.let { id -> FabricLoader.getInstance().getModContainer(id).map { it.metadata.name }.orElse(id) }

    /** Takes the shaders of a pipeline that Sodium is about to draw with. */
    fun follow(shaders: Collection<Identifier>) {
        owner = shaders.firstOrNull { it != SODIUM }?.namespace
    }

    /** For when one of the effects is turned on. Says it once for each mod. */
    fun reportOwner() {
        if (owner != null && owner != reportedOwner) {
            reportedOwner = owner
            LOGGER.warn("(Vibrancy) Smooth vanilla light and global illumination are not available, {} draws terrain with a shader of its own", ownerName)
        }
    }

    fun unavailableReason(): Component? = ownerName?.let { Component.translatable("config.vibrancy.unavailable.terrain_shader", it) }
}
