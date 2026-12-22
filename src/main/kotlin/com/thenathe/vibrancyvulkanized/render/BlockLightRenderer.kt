package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.buffers.GpuBuffer
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTextureView
import com.thenathe.vibrancyvulkanized.VibrancySettings
import com.thenathe.vibrancyvulkanized.rt.RayBudget
import com.thenathe.vibrancyvulkanized.rt.RayTracing
import com.thenathe.vibrancyvulkanized.surface.SurfaceShading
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

    /** Whether any of the light on screen is ray traced. */
    fun isTraced(light: RaytracedLight) = shareOf(light, shadows) > 0f && shadows !== shadowMaps

    /** How much of a light is drawn with a provider. All are 0 if the light can't be drawn yet. */
    private fun shareOf(light: RaytracedLight, provider: LightShadowProvider): Float {
        // ray tracing can fail in the middle of a frame
        val traced = if (shadows !== shadowMaps && shadows.isReady(light)) light.tracedShare ?: 0f else 0f

        return when {
            provider !== shadowMaps -> traced
            shadowMaps.isReady(light) -> 1f - traced
            else -> 0f
        }
    }

    private val providers: List<LightShadowProvider>
        get() = if (shadows === shadowMaps) listOf(shadowMaps) else listOf(shadows, shadowMaps)

    private var frameCount = 0L
    private var lastFrameTime = 0L
    private var frameSeconds = 0f

    // only filled during prepare, and kept because a world can have thousands of lights
    private val lights = ArrayList<RaytracedLight>()
    private val onScreen = ArrayList<RaytracedLight>()
    private val byDistance = Comparator<RaytracedLight> { a, b -> a.distanceSquared.compareTo(b.distanceSquared) }

    private val drawn = ArrayList<RaytracedLight>()

    /** The lights on screen that are drawn, sorted by distance. The same list every frame, with other contents. */
    val visible: List<RaytracedLight>
        get() = drawn

    /** The vertices that are bound while terrain is lit, lights near each other are mostly in the same region. */
    private var boundGeometry: GpuBuffer? = null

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
        if (VibrancySettings.raytracedLightsEnabled) {
            Vibrancy.allBlockLightStorages().forEach { lights.addAll(it.raytracedLights.values) }
        } else {
            shadowMaps.close()
            EntityShadowMaps.close()
        }

        lights.forEach { it.updateDistance(frame.camera) }
        lights.sortWith(byDistance)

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

        lights.filterTo(onScreen) { !it.collectDirty && !it.isCulled(frame.viewport) }
        drawn.clear()
        drawn.addAll(onScreen.subList(0, minOf(onScreen.size, VibrancySettings.maxRaytracedLights)))
        updateLimitFades(onScreen.size)
        visible.forEach { it.prepareDraws() }

        noMaterial
        updateShadows(lights, frame)
        EntityShadowMaps.update(if (shadows.hasEntityShadows) listOf() else visible, frame)

        lights.clear()
        onScreen.clear()
    }

    private fun updateShadows(lights: List<RaytracedLight>, frame: LightFrame) {
        val wasRayTracing = shadows !== shadowMaps

        if (RayTracing.provider(shadowMaps) == null) {
            // global illumination can need the terrain without any light doing so
            RayTracing.update(listOf(), listOf(), frame)
        } else {
            val nearest = RayBudget.count(lights.map { it.distanceSquared }, VibrancySettings.maxRayTracedLights, VibrancySettings.rayTracedLightDistance)
            lights.forEachIndexed { index, light -> light.wantsRays = index < nearest }

            // those that are on their way to a shadow map stay until they got there
            val fading = visible.filter { !it.wantsRays && (it.tracedShare ?: 0f) > 0f }
            RayTracing.update(lights.take(nearest) + fading, visible, frame)
        }

        // asked again, as it can fail in the update
        shadows = RayTracing.provider(shadowMaps) ?: shadowMaps

        if (shadows === shadowMaps) {
            if (wasRayTracing) {
                shadowMaps.catchUp()
            }

            visible.forEach { it.tracedShare = 0f }
            shadowMaps.update(lights, visible, frame)
        } else {
            updateMapsBesideRays(lights, frame)
        }
    }

    /** Every light that isn't only drawn with rays needs a shadow map. */
    private fun updateMapsBesideRays(lights: List<RaytracedLight>, frame: LightFrame) {
        if (VibrancySettings.raysOnlyAtShadowEdges) {
            shadowMaps.update(lights, visible, frame)
        } else {
            val mapped = visible.filter { !it.wantsRays || !shadows.isReady(it) || (it.tracedShare ?: 1f) < 1f }
            // off screen too, so that turning around doesn't show unlit places
            val kept = (mapped + lights.filterNot { it.wantsRays }).distinct()
            shadowMaps.update(kept, mapped, frame)
            shadowMaps.retain(kept)
        }

        for (light in visible) {
            light.tracedShare = RayBudget.share(light.tracedShare, light.wantsRays, shadows.isReady(light), shadowMaps.isReady(light), frameSeconds)
        }
    }

    private fun updateLimitFades(count: Int) {
        val now = System.nanoTime()
        frameSeconds = (now - lastFrameTime) / 1e9f
        lastFrameTime = now
        frameCount++

        visible.forEachIndexed { rank, light ->
            light.updateLimitFade(LightLimit.target(rank, count, VibrancySettings.maxRaytracedLights), frameCount, frameSeconds)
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

        for (provider in providers) {
            if (visible.any { isDrawn(it, provider, translucent) }) {
                render(pass, frame, provider, translucent)
            }
        }
    }

    private fun isDrawn(light: RaytracedLight, provider: LightShadowProvider, translucent: Boolean) =
        (!translucent || light.hasTranslucentDraws) && shareOf(light, provider) > 0f

    private fun render(pass: RenderPass, frame: LightFrame, shadows: LightShadowProvider, translucent: Boolean) {
        val pipeline = LightPipelines.blockLight(shadows, translucent = translucent)

        if (!LightPipelines.use(pass, pipeline)) {
            if (shadows !== shadowMaps && !SurfaceShading.isUsedBy(pipeline)) {
                giveUpRays()
            }

            return
        }

        bindTerrainTextures(pass)
        EntityShadowMaps.bind(pass)
        QuadIndices.bind(pass)
        boundGeometry = null

        for (light in visible) {
            if (!isDrawn(light, shadows, translucent)) {
                continue
            }

            // the game only animates sprites that are on screen in one of its own atlases
            light.animatedTextures.forEach { SpriteUtil.INSTANCE.markSpriteActive(it) }

            // one that changes from one provider to the other is drawn twice
            if (light.render(pass, frame, shadows, shareOf(light, shadows), translucent) && !translucent && (shadows !== shadowMaps || !isTraced(light))) {
                rendered++
            }
        }

        pass.disableScissor()
        boundGeometry = null
    }

    /** For when the driver rejected one of the shaders with rays. Everything has shadow maps from then on. */
    fun giveUpRays() = RayTracing.fail(IllegalStateException("the graphics driver rejected the ray tracing shader"))

    /** Only for [RaytracedLight.render]. */
    fun bindGeometry(pass: RenderPass, buffer: GpuBuffer) {
        if (boundGeometry !== buffer) {
            pass.setVertexBuffer(0, buffer.slice())
            boundGeometry = buffer
        }
    }

    fun renderEntities(pass: RenderPass, frame: LightFrame, translucent: Boolean) {
        if (EntityGeometry.entries.none { it.isVisible && it.hasDraws(translucent) }) {
            return
        }

        val providers = providers
        EntityShadowMaps.bind(pass)

        for (light in visible) {
            for (provider in providers) {
                val share = shareOf(light, provider)

                if (share > 0f) {
                    light.renderDynamic(pass, frame, provider, share, translucent)
                }
            }
        }

        pass.disableScissor()
    }

    /** Binds the shadows of one light and returns the flags to pass to the shader. Those of entities are bound for all lights. */
    fun bindShadows(pass: RenderPass, light: RaytracedLight, shadows: LightShadowProvider) =
        shadows.bind(pass, light) or (light.entityShadows?.flags ?: 0)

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

    /** Frees everything that is kept for lights, until the next [prepare]. */
    fun stop() {
        RayTracing.close()
        shadows = shadowMaps
        drawn.clear()
        shadowMaps.close()
        shadowMaps.catchUp()
    }

    /** When the game exits. */
    fun close() {
        stop()
        EntityShadowMaps.close()
        noMaterialMap.close()
        ShadowMap.getEmpty().close()
    }

    fun bindTerrainTextures(pass: RenderPass) {
        val textures = Minecraft.getInstance().textureManager
        val sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true)

        @Suppress("DEPRECATION")
        pass.setUniform("u_BlockTex", textures.getTexture(TextureAtlas.LOCATION_BLOCKS).textureView(), sampler)
        pass.setUniform("u_MaterialTex", textures.getTexture(Vibrancy.materialAtlasLocation).textureView(), sampler)
        SurfaceShading.bind(pass)
    }
}
