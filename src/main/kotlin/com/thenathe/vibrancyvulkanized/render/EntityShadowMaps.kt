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

    private val maps = IdentityHashMap<RaytracedLight, ShadowMap>()
    private val pool = ShadowMap.Pool(CubeShadowProjection.MAP_WIDTH, CubeShadowProjection.FACE_SIZE, false, "Light entity shadow map")

    val bindGroupLayout: BindGroupLayout = BindGroupLayout.builder().withUniform("u_EntityShadowTex", UniformType.COMBINED_IMAGE_SAMPLER).build()

    val count: Int
        get() = maps.size

    /** [lights] is the ones about to be drawn, nearest first. */
    fun update(lights: List<RaytracedLight>, frame: LightFrame) {
        ShadowMap.empty // has to exist before the render pass that binds it

        val distance = VibrancySettings.entityShadowDistance.toDouble()
        val lit = IdentityHashMap<RaytracedLight, List<EntityGeometry.Entry>>()

        for (light in lights) {
            if (lit.size >= VibrancySettings.maxEntityShadowLights || light.distanceSquared > distance * distance) {
                break
            }

            EntityGeometry.near(light).takeIf { it.isNotEmpty() }?.let { lit[light] = it }
        }

        maps.entries.removeIf { (light, map) ->
            (light !in lit).also { if (it) pool.release(map) }
        }

        for ((light, entities) in lit) {
            draw(light, maps.getOrPut(light) { pool.acquire() }, entities, frame)
        }
    }

    private fun draw(light: RaytracedLight, map: ShadowMap, entities: List<EntityGeometry.Entry>, frame: LightFrame) {
        map.update({ "Update light entity shadow map" }) { pass ->
            for (face in 0 until CubeShadowProjection.FACES) {
                val seen = entities.filter {
                    CubeShadowProjection.isInFace(
                        face,
                        it.bounds.minX - light.x,
                        it.bounds.minY - light.y,
                        it.bounds.minZ - light.z,
                        it.bounds.maxX - light.x,
                        it.bounds.maxY - light.y,
                        it.bounds.maxZ - light.z
                    )
                }

                if (seen.isEmpty()) {
                    continue
                }

                pass.setViewport(face * CubeShadowProjection.FACE_SIZE, 0, CubeShadowProjection.FACE_SIZE, CubeShadowProjection.FACE_SIZE)

                for (draw in seen.flatMap { it.draws }) {
                    if (!LightPipelines.use(pass, LightPipelines.blockLightShadowMap(false, draw.format))) {
                        continue
                    }

                    PushConstants.begin()
                        .vec4(
                            (frame.camera.x - light.x).toFloat(),
                            (frame.camera.y - light.y).toFloat(),
                            (frame.camera.z - light.z).toFloat(),
                            light.info.radius
                        )
                        .vec4(face.toFloat(), 0f, 0f, 0f)
                        .push(pass)
                    draw.draw(pass)
                }
            }
        }
    }

    /** Returns the flags to pass to the shader. */
    fun bind(pass: RenderPass, light: RaytracedLight): Int {
        val map = maps[light]
        pass.setUniform("u_EntityShadowTex", (map ?: ShadowMap.empty).depth, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST))
        return if (map != null) FLAG_ENTITIES else 0
    }

    fun release(light: RaytracedLight) {
        maps.remove(light)?.let { pool.release(it) }
    }

    fun close() {
        maps.keys.toList().forEach(::release)
        pool.close()
    }
}
