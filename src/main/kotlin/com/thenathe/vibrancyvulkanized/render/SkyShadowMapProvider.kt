package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.BindGroupLayout
import com.mojang.renderpearl.api.pipeline.UniformType
import com.mojang.renderpearl.api.textures.FilterMode
import com.thenathe.vibrancyvulkanized.VibrancySettings
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataUnsafe
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass
import net.minecraft.client.Minecraft
import net.minecraft.world.phys.Vec3
import net.typho.vibrancy.Vibrancy
import net.typho.vibrancy.ext.RenderRegionExt
import net.typho.vibrancy.mixin.collection.RenderRegionAccessor
import net.typho.vibrancy.util.ShadowMap
import org.joml.Matrix4f
import org.joml.Matrix4fc
import java.util.IdentityHashMap

/**
 * One map around the camera that gets coarser with distance. Terrain is only drawn again when the light turned, the camera
 * left the block the map is centred on, or terrain changed; entities are in a map of their own.
 */
class SkyShadowMapProvider : SkyShadowProvider {
    companion object {
        private const val FLAG_DYNAMIC = 1
        private const val FLAG_TRANSLUCENT = 2
        private const val FLAG_DYNAMIC_TINT = 4
        /** The map's centre moves in steps of this many blocks. */
        private const val CENTER_STEP = 2

        /** At least how often changes to terrain show while the game's time stands still. */
        private const val REDRAW_NANOSECONDS = 50_000_000L

        private val translucentPasses = listOf(DefaultTerrainRenderPasses.TRANSLUCENT)
    }

    private class RegionDraws(val version: Int, val solid: DrawList?, val translucent: DrawList?) : AutoCloseable {
        override fun close() {
            solid?.close()
            translucent?.close()
        }
    }

    private val draws = IdentityHashMap<RenderRegion, RegionDraws>()

    private var solid: ShadowMap? = null
    private var translucent: ShadowMap? = null
    private var dynamic: ShadowMap? = null
    /** For slimes and other translucent models, created when there is one. */
    private var dynamicTint: ShadowMap? = null
    private var hasTranslucent = false
    private var hasDynamic = false
    private var hasDynamicTint = false

    private val drawnMatrix = Matrix4f().zero()
    private var centerX = 0
    private var centerY = 0
    private var centerZ = 0
    private var drawnTick = Long.MIN_VALUE
    private var drawnNanoseconds = 0L

    var updates = 0
        private set

    /** For the debug screen. */
    val solidMap: ShadowMap?
        get() = solid

    override val shaderDefine = "SHADOW_MAPS"

    override val bindGroupLayout: BindGroupLayout = BindGroupLayout.builder()
        .withUniform("u_ShadowTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .withUniform("u_DynamicShadowTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .withUniform("u_DynamicTintTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .withUniform("u_DynamicTintDepthTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .withUniform("u_TranslucentColorTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .withUniform("u_TranslucentDepthTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .build()

    override val shadowMatrix = Matrix4f()

    override fun unavailableReason(): String? = null

    override fun update(skyMatrix: Matrix4fc, frame: LightFrame) {
        ShadowMap.getEmpty() // has to exist before the render pass that binds it

        val newX = Math.floorDiv(frame.camera.intX, CENTER_STEP) * CENTER_STEP
        val newY = Math.floorDiv(frame.camera.intY, CENTER_STEP) * CENTER_STEP
        val newZ = Math.floorDiv(frame.camera.intZ, CENTER_STEP) * CENTER_STEP
        val moved = newX != centerX || newY != centerY || newZ != centerZ || skyMatrix != drawnMatrix
        val resized = resize()
        val now = System.nanoTime()
        val isDue = drawnTick != frame.gameTime || now - drawnNanoseconds > REDRAW_NANOSECONDS

        // chunks loading in change terrain almost every frame, once per tick is enough for those
        if (moved || resized || (isDue && hasTerrainChanged())) {
            centerX = newX
            centerY = newY
            centerZ = newZ
            drawnMatrix.set(skyMatrix)
            drawnTick = frame.gameTime
            drawnNanoseconds = now
            drawTerrain()
            updates++
        }

        shadowMatrix.set(drawnMatrix).translate(
            (frame.camera.intX - centerX).toFloat(),
            (frame.camera.intY - centerY).toFloat(),
            (frame.camera.intZ - centerZ).toFloat()
        )
        drawEntities(frame)
    }

    /** Returns whether the maps were created or replaced. */
    private fun resize(): Boolean {
        val size = VibrancySettings.skyLightResolution.coerceIn(512, RenderSystem.getDevice().deviceInfo.limits().maxTextureSizeForFormat(GpuFormat.D32_FLOAT))

        if (solid?.width == size && (translucent != null) == VibrancySettings.skyLightTranslucentEnabled) {
            return false
        }

        closeMaps()
        solid = ShadowMap(size, size, false, "Sky light shadow map")
        dynamic = ShadowMap(size / 2, size / 2, false, "Sky light entity shadow map")

        if (VibrancySettings.skyLightTranslucentEnabled) {
            translucent = ShadowMap(size / 2, size / 2, true, "Sky light tint map")
        }

        return true
    }

    private fun loadedRegions(): Collection<RenderRegion> = Vibrancy.getSectionManager()?.regions?.loadedRegions ?: listOf()

    private fun hasTerrainChanged(): Boolean {
        val regions = loadedRegions()

        return regions.size != draws.size || regions.any { draws[it]?.version != (it as RenderRegionExt).`vibrancy$getGeometryVersion`() }
    }

    private fun drawTerrain() {
        val regions = loadedRegions()
        val loaded = IdentityHashMap<RenderRegion, Unit>()
        regions.forEach { loaded[it] = Unit }

        draws.entries.removeIf { (region, draws) ->
            (region !in loaded).also { if (it) draws.close() }
        }

        for (region in regions) {
            val version = (region as RenderRegionExt).`vibrancy$getGeometryVersion`()

            if (draws[region]?.version != version) {
                draws[region]?.close()
                draws[region] = RegionDraws(version, collectDraws(region, Vibrancy.solidPasses), collectDraws(region, translucentPasses))
            }
        }

        QuadIndices.upload()
        drawTerrain(solid!!, "solid") { it.solid }
        hasTranslucent = translucent != null && draws.values.any { it.translucent != null }

        if (hasTranslucent) {
            drawTerrain(translucent!!, "translucent") { it.translucent }
        }
    }

    private fun collectDraws(region: RenderRegion, passes: List<TerrainRenderPass>): DrawList? {
        for (pass in passes) {
            val storage = region.getStorage(pass) ?: continue

            for (section in (region as RenderRegionAccessor).`vibrancy$sections`()) {
                val pMeshData = storage.getDataPointer((section ?: continue).sectionIndex)
                val mask = SectionRenderDataUnsafe.getSliceMask(pMeshData)

                if (mask != 0) {
                    DrawList.Builder.add(pMeshData, mask)
                }
            }
        }

        return DrawList.Builder.build()
    }

    private fun drawTerrain(map: ShadowMap, type: String, list: (RegionDraws) -> DrawList?) {
        map.update({ "Update sky light $type shadow map" }) { pass ->
            if (!LightPipelines.use(pass, LightPipelines.skyLightShadowMap(map.hasColor))) {
                return@update
            }

            pass.setUniform(
                "u_BlockTex",
                Minecraft.getInstance().textureManager.getTexture(Vibrancy.transmissionAtlasLocation).textureView(),
                RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
            )
            QuadIndices.bind(pass)

            for ((region, draws) in draws) {
                val regionList = list(draws) ?: continue
                val resources = region.resources ?: continue

                PushConstants.begin()
                    .mat4(drawnMatrix)
                    .vec4((region.originX - centerX).toFloat(), (region.originY - centerY).toFloat(), (region.originZ - centerZ).toFloat(), 0f)
                    .push(pass)
                pass.setVertexBuffer(0, resources.geometryBuffer.slice())
                regionList.draw(pass)
            }
        }
    }

    private fun drawEntities(frame: LightFrame) {
        val distance = VibrancySettings.skyLightEntityShadowDistance.toDouble()
        val camera = Vec3(frame.camera.x, frame.camera.y, frame.camera.z)
        val isNear = { entry: EntityGeometry.Entry -> entry.hasDraws && entry.bounds.distanceToSqr(camera) <= distance * distance }

        hasDynamic = EntityGeometry.entries.any(isNear)
        hasDynamicTint = translucent != null && EntityGeometry.entries.any { it.castsTint && isNear(it) }

        if (!hasDynamic) {
            return
        }

        val matrix = drawnMatrix.translate(
            (frame.camera.x - centerX).toFloat(),
            (frame.camera.y - centerY).toFloat(),
            (frame.camera.z - centerZ).toFloat(),
            Matrix4f()
        )

        drawEntities(dynamic!!, matrix, isNear)

        if (hasDynamicTint) {
            val tint = dynamicTint ?: ShadowMap(solid!!.width / 4, solid!!.height / 4, true, "Sky light entity tint map").also { dynamicTint = it }
            drawEntities(tint, matrix, isNear)
        }
    }

    private fun drawEntities(map: ShadowMap, matrix: Matrix4f, isNear: (EntityGeometry.Entry) -> Boolean) {
        val isTint = map.hasColor

        map.update({ if (isTint) "Update sky light entity tint map" else "Update sky light entity shadow map" }) { pass ->
            EntityGeometry.drawBatches(pass, { !isTint || it.key.castsTint }, { LightPipelines.skyLightShadowMap(isTint, it) }) { batch ->
                if (batch.collect(isNear)) {
                    PushConstants.begin()
                        .mat4(matrix)
                        .vec4(0f, 0f, 0f, if (isTint || !hasDynamicTint) EntityGeometry.CUTOUT else batch.shadowCutoff)
                        .push(pass)
                    batch.bindTexture(pass)
                    QuadDraws.draw(pass)
                }
            }
        }
    }

    override fun bind(pass: RenderPass): Int {
        val sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
        val tint = translucent.takeIf { hasTranslucent } ?: ShadowMap.getEmpty()
        val entityTint = dynamicTint.takeIf { hasDynamicTint } ?: ShadowMap.getEmpty()

        pass.setUniform("u_ShadowTex", solid!!.depth, sampler)
        pass.setUniform("u_DynamicShadowTex", (dynamic.takeIf { hasDynamic } ?: ShadowMap.getEmpty()).depth, sampler)
        pass.setUniform("u_DynamicTintTex", entityTint.color, sampler)
        pass.setUniform("u_DynamicTintDepthTex", entityTint.depth, sampler)
        pass.setUniform("u_TranslucentColorTex", tint.color, sampler)
        pass.setUniform("u_TranslucentDepthTex", tint.depth, sampler)

        return (if (hasDynamic) FLAG_DYNAMIC else 0) or
            (if (hasTranslucent) FLAG_TRANSLUCENT else 0) or
            (if (hasDynamicTint) FLAG_DYNAMIC_TINT else 0)
    }

    private fun closeMaps() {
        solid?.close()
        translucent?.close()
        dynamic?.close()
        dynamicTint?.close()
        solid = null
        translucent = null
        dynamic = null
        dynamicTint = null
    }

    override fun close() {
        closeMaps()
        draws.values.forEach { it.close() }
        draws.clear()
    }
}
