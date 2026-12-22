package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.logging.LogUtils
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTextureView
import com.thenathe.vibrancyvulkanized.VibrancySettings
import net.caffeinemc.mods.sodium.api.texture.SpriteUtil
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.TextureAtlas
import net.minecraft.world.phys.AABB
import net.typho.vibrancy.Vibrancy
import net.typho.vibrancy.storage.RaytracedLight
import net.typho.vibrancy.util.ShadowMap
import org.joml.Vector4f

/** Draws raytraced lights from all regions, nearest first. */
object BlockLightRenderer {
    private val LOGGER = LogUtils.getLogger()

    /** Lights whose surroundings are looked up again per frame. */
    private const val COLLECTS_PER_FRAME = 64

    /** Set another provider to replace shadow maps, the old one has to be closed. */
    var shadows: LightShadowProvider = ShadowMapProvider()
        set(value) {
            val reason = value.unavailableReason()

            if (reason != null) {
                LOGGER.warn("(Vibrancy) Keeping {}, {} is not available: {}", field.javaClass.simpleName, value.javaClass.simpleName, reason)
                return
            }

            field.close()
            field = value
        }

    private var frameCount = 0L
    private var lastFrameTime = 0L

    /** The lights on screen that are drawn, sorted by distance. */
    var visible: List<RaytracedLight> = listOf()
        private set
    var total = 0
        private set
    var collected = 0
        private set
    var rendered = 0
        private set

    /** Black, for models without a material texture. */
    val noMaterial: GpuTextureView
        get() = noMaterialMap.color

    private val noMaterialMap by lazy {
        ShadowMap(1, 1, true, "No material").also { map -> map.update({ "Clear missing material" }, Vector4f(0f)) { } }
    }

    /** For everything that happens outside of render passes. */
    fun prepare(frame: LightFrame) {
        val lights = ArrayList<RaytracedLight>()

        if (VibrancySettings.raytracedLightsEnabled) {
            Vibrancy.allBlockLightStorages().forEach { lights.addAll(it.raytracedLights.values) }
        }

        lights.forEach { it.updateDistance(frame.camera) }
        lights.sortBy { it.distanceSquared }

        total = lights.size
        collected = 0

        for (light in lights) {
            if (collected >= COLLECTS_PER_FRAME) {
                break
            }

            if (light.collectDirty) {
                light.collect()
                collected++
            }
        }

        val onScreen = lights.filter { !it.collectDirty && !it.isCulled(frame.viewport) }
        visible = onScreen.take(VibrancySettings.maxRaytracedLights)
        updateLimitFades(onScreen.size)
        visible.forEach { it.prepareDraws() }

        noMaterial
        shadows.update(lights, visible, frame)
        EntityShadowMaps.update(visible, frame)
    }

    private fun updateLimitFades(count: Int) {
        val now = System.nanoTime()
        val seconds = (now - lastFrameTime) / 1e9f
        lastFrameTime = now
        frameCount++

        visible.forEachIndexed { rank, light ->
            light.updateLimitFade(LightLimit.target(rank, count, VibrancySettings.maxRaytracedLights), frameCount, seconds)
        }
    }

    /** Whether an entity in [box] could be lit or cast a shadow, going by the lights of the last frame. */
    fun reaches(box: AABB): Boolean {
        val distance = VibrancySettings.entityShadowDistance.toDouble()

        return visible.any {
            it.distanceSquared <= distance * distance && CubeShadowProjection.isInRadius(
                it.info.radius.toDouble(),
                box.minX - it.x,
                box.minY - it.y,
                box.minZ - it.z,
                box.maxX - it.x,
                box.maxY - it.y,
                box.maxZ - it.z
            )
        }
    }

    fun render(pass: RenderPass, frame: LightFrame, translucent: Boolean) {
        if (!translucent) {
            rendered = 0
        }

        val lights = visible.filter { shadows.isReady(it) && (!translucent || it.hasTranslucentDraws) }

        if (lights.isEmpty() || !LightPipelines.use(pass, LightPipelines.blockLight(shadows, translucent = translucent))) {
            return
        }

        bindTerrainTextures(pass)
        QuadIndices.bind(pass)

        for (light in lights) {
            // the game only animates sprites that are on screen in one of its own atlases
            light.animatedTextures.forEach { SpriteUtil.INSTANCE.markSpriteActive(it) }

            if (light.render(pass, frame, translucent) && !translucent) {
                rendered++
            }
        }

        pass.disableScissor()
    }

    fun renderEntities(pass: RenderPass, frame: LightFrame, translucent: Boolean) {
        if (EntityGeometry.entries.none { it.isVisible && it.hasDraws(translucent) }) {
            return
        }

        visible.filter { shadows.isReady(it) }.forEach { it.renderDynamic(pass, frame, translucent) }
        pass.disableScissor()
    }

    /** Binds the shadows of one light and returns the flags to pass to the shader. */
    fun bindShadows(pass: RenderPass, light: RaytracedLight) = shadows.bind(pass, light) or EntityShadowMaps.bind(pass, light)

    fun release(light: RaytracedLight) {
        shadows.release(light)
        EntityShadowMaps.release(light)
    }

    /** When the game exits. */
    fun close() {
        shadows.close()
        EntityShadowMaps.close()
        noMaterialMap.close()
        ShadowMap.empty.close()
    }

    fun bindTerrainTextures(pass: RenderPass) {
        val textures = Minecraft.getInstance().textureManager
        val sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true)

        @Suppress("DEPRECATION")
        pass.setUniform("u_BlockTex", textures.getTexture(TextureAtlas.LOCATION_BLOCKS).textureView(), sampler)
        pass.setUniform("u_MaterialTex", textures.getTexture(Vibrancy.materialAtlasLocation).textureView(), sampler)
    }
}
