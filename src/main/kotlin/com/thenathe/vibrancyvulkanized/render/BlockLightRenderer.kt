package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTextureView
import com.thenathe.vibrancyvulkanized.VibrancySettings
import com.thenathe.vibrancyvulkanized.rt.RayTracing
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
    /** Lights whose surroundings are looked up again per frame. */
    private const val COLLECTS_PER_FRAME = 64

    /** Always there. Lights that [shadows] isn't ready for use these. */
    val shadowMaps = ShadowMapProvider()

    /** Where terrain shadows come from: [shadowMaps], or ray tracing while that is turned on and works. */
    var shadows: LightShadowProvider = shadowMaps
        private set

    /** Null if the light can't be drawn yet. */
    fun shadowsOf(light: RaytracedLight): LightShadowProvider? = when {
        shadows.isReady(light) -> shadows
        shadowMaps.isReady(light) -> shadowMaps
        else -> null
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
        updateShadows(lights, frame)
        EntityShadowMaps.update(if (shadows.hasEntityShadows) listOf() else visible, frame)
    }

    private fun updateShadows(lights: List<RaytracedLight>, frame: LightFrame) {
        val wasRayTracing = shadows !== shadowMaps

        if (RayTracing.provider() != null) {
            RayTracing.update(lights, visible, frame)
        }

        // asked again, as it can fail in the update
        shadows = RayTracing.provider() ?: shadowMaps

        if (shadows === shadowMaps) {
            if (wasRayTracing) {
                shadowMaps.catchUp()
            }

            shadowMaps.update(lights, visible, frame)
        } else {
            val waiting = visible.filterNot { shadows.isReady(it) }
            shadowMaps.update(waiting, waiting, frame)
            shadowMaps.retain(waiting)
        }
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

        for ((shadows, lights) in visible.filter { !translucent || it.hasTranslucentDraws }.groupBy(::shadowsOf)) {
            if (shadows != null) {
                render(pass, frame, shadows, lights, translucent)
            }
        }
    }

    private fun render(pass: RenderPass, frame: LightFrame, shadows: LightShadowProvider, lights: List<RaytracedLight>, translucent: Boolean) {
        if (!LightPipelines.use(pass, LightPipelines.blockLight(shadows, translucent = translucent))) {
            if (shadows !== shadowMaps) {
                RayTracing.fail(IllegalStateException("the graphics driver rejected the ray tracing shader"))
            }

            return
        }

        bindTerrainTextures(pass)
        QuadIndices.bind(pass)

        for (light in lights) {
            // the game only animates sprites that are on screen in one of its own atlases
            light.animatedTextures.forEach { SpriteUtil.INSTANCE.markSpriteActive(it) }

            if (light.render(pass, frame, shadows, translucent) && !translucent) {
                rendered++
            }
        }

        pass.disableScissor()
    }

    fun renderEntities(pass: RenderPass, frame: LightFrame, translucent: Boolean) {
        if (EntityGeometry.entries.none { it.isVisible && it.hasDraws(translucent) }) {
            return
        }

        visible.forEach { light -> shadowsOf(light)?.let { light.renderDynamic(pass, frame, it, translucent) } }
        pass.disableScissor()
    }

    /** Binds the shadows of one light and returns the flags to pass to the shader. */
    fun bindShadows(pass: RenderPass, light: RaytracedLight, shadows: LightShadowProvider) =
        shadows.bind(pass, light) or EntityShadowMaps.bind(pass, light)

    /** Blocks near the light changed. */
    fun invalidate(light: RaytracedLight) {
        shadowMaps.invalidate(light)

        if (shadows !== shadowMaps) {
            shadows.invalidate(light)
        }
    }

    fun release(light: RaytracedLight) {
        shadowMaps.release(light)

        if (shadows !== shadowMaps) {
            shadows.release(light)
        }

        EntityShadowMaps.release(light)
    }

    /** When the game exits. */
    fun close() {
        RayTracing.close()
        shadows = shadowMaps
        shadowMaps.close()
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
