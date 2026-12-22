package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.BindGroupLayout
import com.mojang.renderpearl.api.pipeline.UniformType
import com.mojang.renderpearl.api.textures.FilterMode
import com.thenathe.vibrancyvulkanized.VibrancySettings
import net.typho.vibrancy.storage.RaytracedLight
import net.typho.vibrancy.util.ShadowMap

/**
 * Shadows of entities and block entities from the nearest block lights, redrawn every frame. Independent of where terrain
 * shadows come from, see [LightShadowProvider].
 *
 * The maps of all lights are rows of one texture. As they are drawn again every frame anyway, that takes a single render
 * pass, in which every entity texture is bound once.
 */
object EntityShadowMaps {
    private const val FLAG_ENTITIES = 1
    private const val FLAG_TINT = 4
    private const val FIRST_ROWS = 4

    private var solidMaps: ShadowMap? = null
    /** Created when there are slimes or other translucent models near a light. */
    private var tintMaps: ShadowMap? = null

    /** The lights that have a map in this frame, by row. */
    private val lit = ArrayList<RaytracedLight>()
    /** For each of [lit], the faces that every entry can be seen in. 0 is out of reach. */
    private var facesOfEntries = IntArray(256)

    val bindGroupLayout: BindGroupLayout = BindGroupLayout.builder()
        .withUniform("u_EntityShadowTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .withUniform("u_EntityTintTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .withUniform("u_EntityTintDepthTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .build()

    val count: Int
        get() = lit.size

    /** [lights] is the ones about to be drawn, nearest first. */
    fun update(lights: List<RaytracedLight>, frame: LightFrame) {
        ShadowMap.getEmpty() // has to exist before the render pass that binds it
        forgetLights()
        findLitEntries(lights)

        if (lit.isEmpty()) {
            return
        }

        solidMaps = withRows(solidMaps, lit.size, false, "Light entity shadow maps").also { draw(it, frame) }

        if (lit.any { it.entityShadows!!.hasTint }) {
            tintMaps = withRows(tintMaps, lit.size, true, "Light entity tint maps").also { draw(it, frame) }
        }
    }

    private fun forgetLights() {
        lit.forEach { it.entityShadows = null }
        lit.clear()
    }

    private fun findLitEntries(lights: List<RaytracedLight>) {
        val entries = EntityGeometry.entries
        val distance = VibrancySettings.entityShadowDistance.toDouble()

        if (entries.isEmpty()) {
            return
        }

        val limit = minOf(VibrancySettings.maxEntityShadowLights, mostRows())

        for (light in lights) {
            if (lit.size >= limit || light.distanceSquared > distance * distance) {
                break
            }

            val start = lit.size * entries.size
            var isLit = false
            var hasTint = false

            if (facesOfEntries.size < start + entries.size) {
                facesOfEntries = facesOfEntries.copyOf(maxOf(facesOfEntries.size * 2, start + entries.size))
            }

            for (entry in entries) {
                val faces = if (entry.hasDraws && entry.isReachedBy(light)) entry.facesSeenFrom(light) else 0
                facesOfEntries[start + entry.index] = faces
                isLit = isLit || faces != 0
                hasTint = hasTint || (faces != 0 && entry.castsTint)
            }

            if (isLit) {
                light.entityShadows = Row(lit.size, hasTint)
                lit.add(light)
            }
        }
    }

    /** Where a light's maps are. */
    class Row(@JvmField val index: Int, @JvmField val hasTint: Boolean) {
        val flags: Int
            get() = if (hasTint) FLAG_ENTITIES or FLAG_TINT else FLAG_ENTITIES
    }

    /** What fits into the largest texture of the device. */
    private fun mostRows() =
        RenderSystem.getDevice().deviceInfo.limits().maxTextureSizeForFormat(GpuFormat.D32_FLOAT) / CubeShadowProjection.FACE_SIZE

    /** Twice the [current] rows if that is enough for [needed], so that a growing crowd doesn't need a new texture every frame. */
    fun grownRows(current: Int, needed: Int, most: Int) = maxOf(needed, minOf(maxOf(current * 2, FIRST_ROWS), most))

    /** Returns [maps] if it is large enough, or else a new texture in its place. */
    private fun withRows(maps: ShadowMap?, rows: Int, hasColor: Boolean, name: String): ShadowMap {
        val current = maps?.let { it.height / CubeShadowProjection.FACE_SIZE } ?: 0

        if (maps != null && current >= rows) {
            return maps
        }

        maps?.close()
        return ShadowMap(CubeShadowProjection.MAP_WIDTH, grownRows(current, rows, mostRows()) * CubeShadowProjection.FACE_SIZE, hasColor, name)
    }

    private fun draw(maps: ShadowMap, frame: LightFrame) {
        val isTint = maps.hasColor

        maps.update({ if (isTint) "Update light entity tint maps" else "Update light entity shadow maps" }) { pass ->
            EntityGeometry.drawBatches(pass, { !isTint || it.key.castsTint }, { LightPipelines.blockLightShadowMap(isTint, it) }) { batch ->
                batch.bindTexture(pass)

                for (row in lit.indices) {
                    drawRow(pass, batch, row, isTint, frame)
                }
            }
        }
    }

    private fun drawRow(pass: RenderPass, batch: EntityBatch, row: Int, isTint: Boolean, frame: LightFrame) {
        val light = lit[row]
        val start = row * EntityGeometry.entries.size
        var faces = 0

        for (part in 0 until batch.size) {
            faces = faces or facesOfEntries[start + batch.entry(part).index]
        }

        for (face in 0 until CubeShadowProjection.FACES) {
            if (faces and (1 shl face) == 0) {
                continue
            }

            batch.collect { facesOfEntries[start + it.index] and (1 shl face) != 0 }
            pass.setViewport(
                face * CubeShadowProjection.FACE_SIZE,
                row * CubeShadowProjection.FACE_SIZE,
                CubeShadowProjection.FACE_SIZE,
                CubeShadowProjection.FACE_SIZE
            )
            PushConstants.begin()
                .vec4(
                    (frame.camera.x - light.x).toFloat(),
                    (frame.camera.y - light.y).toFloat(),
                    (frame.camera.z - light.z).toFloat(),
                    light.info.radius
                )
                .vec4(face.toFloat(), if (isTint) EntityGeometry.CUTOUT else batch.shadowCutoff, 0f, 0f)
                .push(pass)
            QuadDraws.draw(pass)
        }
    }

    /** The same for all lights of a pass, which tell their [Row] with their other constants. */
    fun bind(pass: RenderPass) {
        val sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
        val tint = tintMaps ?: ShadowMap.getEmpty()

        pass.setUniform("u_EntityShadowTex", (solidMaps ?: ShadowMap.getEmpty()).depth, sampler)
        pass.setUniform("u_EntityTintTex", tint.color, sampler)
        pass.setUniform("u_EntityTintDepthTex", tint.depth, sampler)
    }

    fun release(light: RaytracedLight) {
        if (light.entityShadows != null) {
            light.entityShadows = null
            lit.remove(light)
        }
    }

    fun close() {
        forgetLights()
        solidMaps?.close()
        tintMaps?.close()
        solidMaps = null
        tintMaps = null
    }
}
