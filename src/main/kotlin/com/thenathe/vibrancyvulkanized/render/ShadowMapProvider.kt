package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.BindGroupLayout
import com.mojang.renderpearl.api.pipeline.UniformType
import com.mojang.renderpearl.api.textures.FilterMode
import com.thenathe.vibrancyvulkanized.VibrancySettings
import net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataUnsafe
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass
import net.minecraft.client.Minecraft
import net.typho.vibrancy.Vibrancy
import net.typho.vibrancy.storage.RaytracedLight
import net.typho.vibrancy.util.ShadowMap
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Renders the terrain around every light into six 90 degree views. Each light has a map of solid blocks, and one of
 * translucent blocks with their colour if there are any.
 */
class ShadowMapProvider : LightShadowProvider {
    companion object {
        // 1 is taken by entity shadows
        private const val FLAG_TRANSLUCENT = 2
        /** How far from the camera, in blocks, animated textures are kept up to date. */
        private const val ANIMATION_DISTANCE = 32

        private val translucentPasses = listOf(DefaultTerrainRenderPasses.TRANSLUCENT)
    }

    private class Maps {
        var solid: ShadowMap? = null
        var translucent: ShadowMap? = null
        var solidDirty = true
        var translucentDirty = true
        var lastAnimated = Long.MIN_VALUE

        val isDirty: Boolean
            get() = solidDirty || translucentDirty
    }

    private class FaceDraws(val region: RenderRegion, val face: Int, val list: DrawList)

    private val maps = IdentityHashMap<RaytracedLight, Maps>()
    private val solidPool = ShadowMap.Pool(CubeShadowProjection.MAP_WIDTH, CubeShadowProjection.FACE_SIZE, false, "Light shadow map")
    private val translucentPool = ShadowMap.Pool(CubeShadowProjection.MAP_WIDTH, CubeShadowProjection.FACE_SIZE, true, "Light tint map")

    private var ignoreBudget = false

    var updatedMaps = 0
        private set

    override val shaderDefine = "SHADOW_MAPS"

    override val bindGroupLayout: BindGroupLayout = BindGroupLayout.builder()
        .withUniform("u_ShadowTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .withUniform("u_TranslucentColorTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .withUniform("u_TranslucentDepthTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .build()

    override fun unavailableReason(): String? = null

    override fun update(lights: List<RaytracedLight>, visible: List<RaytracedLight>, frame: LightFrame) {
        ShadowMap.getEmpty() // has to exist before the render pass that binds it
        updatedMaps = 0

        val kept = minOf(lights.size, VibrancySettings.maxRaytracedLights * 2)

        for (index in kept until lights.size) {
            release(lights[index])
        }

        // the visible ones first, the rest gets what is left so that turning around doesn't show unlit places
        val budget = if (ignoreBudget) maxOf(visible.size, VibrancySettings.shadowMapUpdatesPerFrame) else VibrancySettings.shadowMapUpdatesPerFrame
        ignoreBudget = false
        val left = updateDirty(visible, visible.size, budget)
        updateDirty(lights, kept, left)
        updateAnimated(visible, frame)
    }

    /** Goes through the first [count] lights and returns what is left of the [budget]. */
    private fun updateDirty(lights: List<RaytracedLight>, count: Int, budget: Int): Int {
        var left = budget

        for (index in 0 until count) {
            if (left <= 0) {
                break
            }

            val light = lights[index]
            val maps = maps.getOrPut(light) { Maps() }

            if (maps.isDirty) {
                updateStatic(light, maps)
                left--
            }
        }

        return left
    }

    private fun updateAnimated(visible: List<RaytracedLight>, frame: LightFrame) {
        var budget = VibrancySettings.animatedShadowMapUpdatesPerFrame

        for (light in visible) {
            if (budget <= 0 || light.distanceSquared > ANIMATION_DISTANCE * ANIMATION_DISTANCE) {
                break
            }

            val maps = maps[light] ?: continue

            if (light.animatedTextures.isEmpty() || maps.solid == null || maps.isDirty || maps.lastAnimated == frame.gameTime) {
                continue
            }

            maps.lastAnimated = frame.gameTime
            maps.solidDirty = light.animatedCutout
            maps.translucentDirty = true
            updateStatic(light, maps)
            budget--
        }
    }

    private fun updateStatic(light: RaytracedLight, maps: Maps) {
        if (maps.solidDirty) {
            val draws = collectDraws(light, Vibrancy.solidPasses, true)
            val map = maps.solid ?: solidPool.acquire().also { maps.solid = it }
            draw(light, map, draws, "solid")
            maps.solidDirty = false
        }

        if (maps.translucentDirty) {
            val draws = collectDraws(light, translucentPasses, false)

            if (draws.isEmpty()) {
                maps.translucent?.let { translucentPool.release(it) }
                maps.translucent = null
            } else {
                val map = maps.translucent ?: translucentPool.acquire().also { maps.translucent = it }
                draw(light, map, draws, "translucent")
            }

            maps.translucentDirty = false
        }

        light.numUpdates++
        updatedMaps++
    }

    /** What each of the six views can see. */
    private fun collectDraws(light: RaytracedLight, passes: List<TerrainRenderPass>, cullFacings: Boolean): List<FaceDraws> {
        val draws = mutableListOf<FaceDraws>()

        for ((region, sections) in light.sections) {
            for (face in 0 until CubeShadowProjection.FACES) {
                for (pass in passes) {
                    val storage = region.getStorage(pass) ?: continue

                    for (section in sections) {
                        val pMeshData = storage.getDataPointer(section.sectionIndex)
                        var mask = SectionRenderDataUnsafe.getSliceMask(pMeshData)

                        if (cullFacings) {
                            mask = mask and DefaultChunkRenderer.getVisibleFaces(light.pos.x, light.pos.y, light.pos.z, section.chunkX, section.chunkY, section.chunkZ)
                        }

                        // one block of slack for models that reach out of their section
                        if (mask != 0 && CubeShadowProjection.isInFace(
                                face,
                                section.originX - 1 - light.x,
                                section.originY - 1 - light.y,
                                section.originZ - 1 - light.z,
                                section.originX + 17 - light.x,
                                section.originY + 17 - light.y,
                                section.originZ + 17 - light.z
                            )
                        ) {
                            DrawList.Builder.add(pMeshData, mask)
                        }
                    }
                }

                DrawList.Builder.build()?.let { draws.add(FaceDraws(region, face, it)) }
            }
        }

        return draws
    }

    private fun draw(light: RaytracedLight, map: ShadowMap, draws: List<FaceDraws>, type: String) {
        QuadIndices.upload()

        map.update({ "Update light $type shadow map" }) { pass ->
            if (!LightPipelines.use(pass, LightPipelines.blockLightShadowMap(map.hasColor))) {
                return@update
            }

            pass.setUniform(
                "u_BlockTex",
                Minecraft.getInstance().textureManager.getTexture(Vibrancy.transmissionAtlasLocation).textureView(),
                RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
            )
            QuadIndices.bind(pass)

            for (draw in draws) {
                val resources = draw.region.resources ?: continue

                pass.setViewport(draw.face * CubeShadowProjection.FACE_SIZE, 0, CubeShadowProjection.FACE_SIZE, CubeShadowProjection.FACE_SIZE)
                PushConstants.begin()
                    .vec4(
                        (draw.region.originX - light.x).toFloat(),
                        (draw.region.originY - light.y).toFloat(),
                        (draw.region.originZ - light.z).toFloat(),
                        light.info.radius
                    )
                    .vec4(draw.face.toFloat(), 0f, 0f, 0f)
                    .push(pass)
                pass.setVertexBuffer(0, resources.geometryBuffer.slice())
                draw.list.draw(pass)
            }
        }

        draws.forEach { it.list.close() }
    }

    override fun isReady(light: RaytracedLight) = maps[light]?.solid != null

    /** For the debug screen. */
    fun getSolidMap(light: RaytracedLight) = maps[light]?.solid

    fun getTranslucentMap(light: RaytracedLight) = maps[light]?.translucent

    fun isDirty(light: RaytracedLight) = maps[light]?.isDirty ?: true

    override fun bind(pass: RenderPass, light: RaytracedLight): Int {
        val sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
        pass.setUniform("u_TranslucentColorTex", (getTranslucentMap(light) ?: ShadowMap.getEmpty()).color, sampler)
        return bindDepths(pass, light)
    }

    /** What is needed to find out where shadows are, without their colour. The light doesn't have to be ready. */
    fun bindDepths(pass: RenderPass, light: RaytracedLight): Int {
        val translucent = getTranslucentMap(light)
        val sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)

        pass.setUniform("u_ShadowTex", (getSolidMap(light) ?: ShadowMap.getEmpty()).depth, sampler)
        pass.setUniform("u_TranslucentDepthTex", (translucent ?: ShadowMap.getEmpty()).depth, sampler)

        return if (translucent != null) FLAG_TRANSLUCENT else 0
    }

    override fun invalidate(light: RaytracedLight) {
        maps[light]?.let {
            it.solidDirty = true
            it.translucentDirty = true
        }
    }

    /** Draws the maps of all visible lights in the next update, for when they were lit another way until now. */
    fun catchUp() {
        ignoreBudget = true
    }

    /** Frees the maps of all other lights. */
    fun retain(lights: Collection<RaytracedLight>) {
        if (maps.isNotEmpty()) {
            val kept = Collections.newSetFromMap(IdentityHashMap<RaytracedLight, Boolean>())
            kept.addAll(lights)
            maps.keys.filter { it !in kept }.forEach(::release)
        }
    }

    override fun release(light: RaytracedLight) {
        val maps = maps.remove(light) ?: return
        maps.solid?.let { solidPool.release(it) }
        maps.translucent?.let { translucentPool.release(it) }
    }

    override fun close() {
        maps.keys.toList().forEach(::release)
        solidPool.close()
        translucentPool.close()
    }
}
