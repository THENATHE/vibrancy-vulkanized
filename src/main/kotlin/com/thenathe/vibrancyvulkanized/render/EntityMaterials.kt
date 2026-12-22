package com.thenathe.vibrancyvulkanized.render

import com.mojang.renderpearl.api.textures.GpuTextureView
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.TextureAtlas
import net.minecraft.resources.Identifier
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.server.packs.resources.ResourceManagerReloadListener
import net.typho.vibrancy.Vibrancy
import java.util.IdentityHashMap

/**
 * How shiny entity textures are. For `textures/entity/x.png` that is the red channel of `textures/rtx/material/entity/x.png`
 * from a resource pack, like for blocks. Metal without one uses its own texture, whose bright parts are the polished ones.
 */
object EntityMaterials : ResourceManagerReloadListener {
    /** Player skins and other textures that come and go would otherwise pile up. */
    private const val MAX_CACHED = 512

    private val metals = setOf("iron", "gold", "diamond", "netherite", "chainmail", "copper")
    private val cache = IdentityHashMap<GpuTextureView, GpuTextureView>()

    /** Can load a texture, so not during render passes. */
    fun of(texture: GpuTextureView): GpuTextureView {
        if (cache.size >= MAX_CACHED) {
            cache.clear()
        }

        return cache.getOrPut(texture) { find(texture) }
    }

    private fun find(texture: GpuTextureView): GpuTextureView {
        val textures = Minecraft.getInstance().textureManager
        val id = textures.byPath.entries.firstOrNull { it.value.current?.textureView() === texture }?.key ?: return BlockLightRenderer.noMaterial

        @Suppress("DEPRECATION")
        if (id == TextureAtlas.LOCATION_BLOCKS) {
            return textures.getTexture(Vibrancy.materialAtlasLocation).textureView()
        }

        val material = materialPath(id)

        return when {
            material != null && Minecraft.getInstance().resourceManager.getResource(material).isPresent -> textures.getTexture(material).textureView()
            isMetal(id) -> texture
            else -> BlockLightRenderer.noMaterial
        }
    }

    fun materialPath(texture: Identifier): Identifier? =
        if (texture.path.startsWith("textures/entity/")) texture.withPath { "textures/rtx/material/" + it.removePrefix("textures/") } else null

    fun isMetal(texture: Identifier): Boolean {
        val path = texture.path.removePrefix("textures/entity/").removeSuffix(".png")

        return when (path.substringBefore('/')) {
            "equipment" -> path.substringAfterLast('/') in metals
            "iron_golem", "copper_golem" -> true
            else -> false
        }
    }

    override fun onResourceManagerReload(manager: ResourceManager) = cache.clear()
}
