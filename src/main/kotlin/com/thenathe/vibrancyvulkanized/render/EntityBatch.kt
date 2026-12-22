package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.VertexFormat
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuSampler
import com.mojang.renderpearl.api.textures.GpuTextureView
import net.minecraft.client.renderer.StagedVertexBuffer

/**
 * Parts of models that only differ in their vertices, so that one bind is enough for all of them and any selection can go
 * into a single call. Their order doesn't matter: light is added up, and shadow maps keep what is nearest.
 */
class EntityBatch(@JvmField val key: Key) {
    /** Formats, textures and samplers are compared by identity, as the game has one object for each. */
    class Key(
        @JvmField
        val format: VertexFormat,
        @JvmField
        val texture: GpuTextureView,
        @JvmField
        val sampler: GpuSampler,
        /** Drawn after everything solid, and blended with it. */
        @JvmField
        val isTranslucent: Boolean,
        /** Lets light through where it is translucent. */
        @JvmField
        val castsTint: Boolean
    ) {
        override fun equals(other: Any?) = other is Key &&
            format === other.format &&
            texture === other.texture &&
            sampler === other.sampler &&
            isTranslucent == other.isTranslucent &&
            castsTint == other.castsTint

        override fun hashCode(): Int {
            var hash = System.identityHashCode(texture)
            hash = hash * 31 + System.identityHashCode(format)
            hash = hash * 31 + System.identityHashCode(sampler)
            return hash * 4 + (if (isTranslucent) 2 else 0) + (if (castsTint) 1 else 0)
        }
    }

    /** The alpha from which it stops light entirely. */
    val shadowCutoff: Float
        get() = if (key.castsTint) EntityGeometry.TINT_CUTOFF else EntityGeometry.CUTOUT

    /** Whether models say how bright it is where they are. Without that there is no telling how bright it is already, or whether the sky is above it. */
    val hasLightLevel = key.format.contains("UV2")

    private lateinit var material: GpuTextureView

    // one of each for every part
    private val entries = ArrayList<EntityGeometry.Entry>()
    private val stagedDraws = ArrayList<StagedVertexBuffer.Draw>()
    private var indexCounts = IntArray(16)
    private var baseVertices = IntArray(16)

    val size: Int
        get() = entries.size

    fun entry(part: Int) = entries[part]

    internal fun add(entry: EntityGeometry.Entry, draw: StagedVertexBuffer.Draw) {
        entries.add(entry)
        stagedDraws.add(draw)
    }

    /** Looks up where the vertices ended up. Outside of render passes, as the material can be a texture that isn't loaded yet. */
    internal fun onUploaded() {
        if (indexCounts.size < size) {
            indexCounts = IntArray(size * 2)
            baseVertices = IntArray(size * 2)
        }

        for (part in 0 until size) {
            val draw = stagedDraws[part]
            indexCounts[part] = draw.indexCount
            baseVertices[part] = draw.vertexOffset / key.format.vertexSize
            QuadIndices.require(draw.indexCount)
        }

        stagedDraws.clear()
        material = EntityMaterials.of(key.texture)
    }

    internal fun clear() {
        entries.clear()
        stagedDraws.clear()
    }

    fun bindTexture(pass: RenderPass) {
        pass.setUniform("u_BlockTex", key.texture, key.sampler)
    }

    fun bindMaterial(pass: RenderPass) {
        pass.setUniform("u_MaterialTex", material, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST))
    }

    fun collect(part: Int) {
        QuadDraws.add(indexCounts[part], baseVertices[part])
    }

    /** Adds the parts of all entries that [isWanted] to [QuadDraws]. Returns false if there are none. */
    inline fun collect(isWanted: (EntityGeometry.Entry) -> Boolean): Boolean {
        for (part in 0 until size) {
            if (isWanted(entry(part))) {
                collect(part)
            }
        }

        return !QuadDraws.isEmpty()
    }
}
