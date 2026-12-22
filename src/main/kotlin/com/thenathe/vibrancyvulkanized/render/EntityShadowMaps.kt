package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.BindGroupLayout
import com.mojang.renderpearl.api.pipeline.UniformType
import com.mojang.renderpearl.api.textures.FilterMode
import com.thenathe.vibrancyvulkanized.VibrancySettings
import net.typho.vibrancy.storage.RaytracedLight
import net.typho.vibrancy.util.ShadowMap
import java.util.IdentityHashMap

/**
 * Shadows of entities and block entities from the nearest block lights, redrawn every frame. Independent of where terrain
 * shadows come from, see [LightShadowProvider].
 */
object EntityShadowMaps {
    private const val FLAG_ENTITIES = 1
    private const val FLAG_TINT = 4

    private class Maps {
        var solid: ShadowMap? = null
        /** Only for lights near slimes and other translucent models. */
        var tint: ShadowMap? = null
        var lastUpdate = 0L
    }

    private val maps = IdentityHashMap<RaytracedLight, Maps>()
    private val pool = ShadowMap.Pool(CubeShadowProjection.MAP_WIDTH, CubeShadowProjection.FACE_SIZE, false, "Light entity shadow map")
    private val tintPool = ShadowMap.Pool(CubeShadowProjection.MAP_WIDTH, CubeShadowProjection.FACE_SIZE, true, "Light entity tint map")

    /** The lights that get a map in this update. */
    private val lit = ArrayList<RaytracedLight>()
    /** For each of [lit], the faces that every entry can be seen in. 0 is out of reach. */
    private var facesOfEntries = IntArray(256)
    private var updateCount = 0L

    val bindGroupLayout: BindGroupLayout = BindGroupLayout.builder()
        .withUniform("u_EntityShadowTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .withUniform("u_EntityTintTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .withUniform("u_EntityTintDepthTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .build()

    val count: Int
        get() = maps.size

    /** [lights] is the ones about to be drawn, nearest first. */
    fun update(lights: List<RaytracedLight>, frame: LightFrame) {
        ShadowMap.empty // has to exist before the render pass that binds it
        updateCount++
        findLitEntries(lights)

        for (light in lit) {
            maps.getOrPut(light) { Maps() }.lastUpdate = updateCount
        }

        maps.values.removeIf { unused ->
            (unused.lastUpdate != updateCount).also { if (it) giveBack(unused) }
        }

        for (index in lit.indices) {
            val light = lit[index]
            val maps = maps.getValue(light)
            val solid = maps.solid ?: pool.acquire().also { maps.solid = it }
            draw(light, solid, index, frame)

            if (EntityGeometry.entries.any { it.castsTint && facesOf(index, it) != 0 }) {
                val tint = maps.tint ?: tintPool.acquire().also { maps.tint = it }
                draw(light, tint, index, frame)
            } else {
                maps.tint?.let { tintPool.release(it) }
                maps.tint = null
            }
        }
    }

    private fun findLitEntries(lights: List<RaytracedLight>) {
        val entries = EntityGeometry.entries
        val distance = VibrancySettings.entityShadowDistance.toDouble()
        lit.clear()

        if (entries.isEmpty()) {
            return
        }

        for (light in lights) {
            if (lit.size >= VibrancySettings.maxEntityShadowLights || light.distanceSquared > distance * distance) {
                break
            }

            val start = lit.size * entries.size
            var isLit = false

            if (facesOfEntries.size < start + entries.size) {
                facesOfEntries = facesOfEntries.copyOf(maxOf(facesOfEntries.size * 2, start + entries.size))
            }

            for (entry in entries) {
                val faces = if (entry.hasDraws && entry.isReachedBy(light)) entry.facesSeenFrom(light) else 0
                facesOfEntries[start + entry.index] = faces
                isLit = isLit || faces != 0
            }

            if (isLit) {
                lit.add(light)
            }
        }
    }

    private fun facesOf(litIndex: Int, entry: EntityGeometry.Entry) = facesOfEntries[litIndex * EntityGeometry.entries.size + entry.index]

    private fun draw(light: RaytracedLight, map: ShadowMap, litIndex: Int, frame: LightFrame) {
        val isTint = map.hasColor

        map.update({ if (isTint) "Update light entity tint map" else "Update light entity shadow map" }) { pass ->
            EntityGeometry.drawBatches(pass, { !isTint || it.key.castsTint }, { LightPipelines.blockLightShadowMap(isTint, it) }) { batch ->
                var isBound = false

                for (face in 0 until CubeShadowProjection.FACES) {
                    if (!batch.collect { facesOf(litIndex, it) and (1 shl face) != 0 }) {
                        continue
                    }

                    if (!isBound) {
                        batch.bindTexture(pass)
                        isBound = true
                    }

                    pass.setViewport(face * CubeShadowProjection.FACE_SIZE, 0, CubeShadowProjection.FACE_SIZE, CubeShadowProjection.FACE_SIZE)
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
        }
    }

    /** Returns the flags to pass to the shader. */
    fun bind(pass: RenderPass, light: RaytracedLight): Int {
        val maps = maps[light]
        val solid = maps?.solid
        val tint = maps?.tint
        val sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)

        pass.setUniform("u_EntityShadowTex", (solid ?: ShadowMap.empty).depth, sampler)
        pass.setUniform("u_EntityTintTex", (tint ?: ShadowMap.empty).color, sampler)
        pass.setUniform("u_EntityTintDepthTex", (tint ?: ShadowMap.empty).depth, sampler)

        return (if (solid != null) FLAG_ENTITIES else 0) or (if (tint != null) FLAG_TINT else 0)
    }

    private fun giveBack(maps: Maps) {
        maps.solid?.let { pool.release(it) }
        maps.tint?.let { tintPool.release(it) }
    }

    fun release(light: RaytracedLight) {
        maps.remove(light)?.let { giveBack(it) }
    }

    fun close() {
        maps.values.forEach { giveBack(it) }
        maps.clear()
        pool.close()
        tintPool.close()
    }
}
