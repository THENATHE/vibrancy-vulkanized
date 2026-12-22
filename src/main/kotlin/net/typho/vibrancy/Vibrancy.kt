package net.typho.vibrancy

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.platform.InputConstants
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTextureView
import com.thenathe.vibrancyvulkanized.VibrancySettings
import com.thenathe.vibrancyvulkanized.ambient.AmbientLight
import com.thenathe.vibrancyvulkanized.ambient.AmbientTerrain
import com.thenathe.vibrancyvulkanized.ambient.EntityIllumination
import com.thenathe.vibrancyvulkanized.config.VibrancyConfig
import com.thenathe.vibrancyvulkanized.render.BlockLightRenderer
import com.thenathe.vibrancyvulkanized.render.EntityGeometry
import com.thenathe.vibrancyvulkanized.render.EntityMaterials
import com.thenathe.vibrancyvulkanized.render.EntityShadowMaps
import com.thenathe.vibrancyvulkanized.render.LightFrame
import com.thenathe.vibrancyvulkanized.render.LightPipelines
import com.thenathe.vibrancyvulkanized.render.QuadIndices
import com.thenathe.vibrancyvulkanized.render.SpriteScaling
import com.thenathe.vibrancyvulkanized.render.SubtleLightAtlas
import com.thenathe.vibrancyvulkanized.render.TranslucentDepth
import com.thenathe.vibrancyvulkanized.rt.RayTracing
import com.thenathe.vibrancyvulkanized.surface.SurfaceFiles
import com.thenathe.vibrancyvulkanized.surface.SurfaceShading
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport
import net.caffeinemc.mods.sodium.client.render.viewport.ViewportProvider
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.CommonLifecycleEvents
import net.fabricmc.fabric.api.resource.v1.ResourceLoader
import net.fabricmc.fabric.api.resource.v1.reloader.ResourceReloaderKeys
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.debug.DebugScreenEntry
import net.minecraft.client.core.registries.BuiltInClientRegistries
import net.minecraft.client.core.registries.ClientRegistries
import net.minecraft.client.renderer.RenderPassLayouts
import net.minecraft.client.renderer.state.level.LevelRenderState
import net.minecraft.client.renderer.texture.SpriteContents
import net.minecraft.client.renderer.texture.TextureAtlas
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.client.resources.metadata.animation.FrameSize
import net.minecraft.core.BlockPos
import net.minecraft.core.Registry
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.server.packs.PackType
import net.minecraft.server.packs.resources.ResourceManagerReloadListener
import net.minecraft.world.phys.Vec3
import net.typho.vibrancy.debug.VibrancyDebugInfo
import net.typho.vibrancy.ext.RenderRegionExt
import net.typho.vibrancy.ext.SpriteContentsExt
import net.typho.vibrancy.mixin.atlas.AnimatedTextureAccessor
import net.typho.vibrancy.mixin.atlas.SpriteContentsAccessor
import net.typho.vibrancy.mixin.collection.SodiumWorldRendererAccessor
import net.typho.vibrancy.mixin.render.RenderSectionManagerAccessor
import net.typho.vibrancy.storage.BlockLightStorage
import net.typho.vibrancy.storage.RaytracedLight
import net.typho.vibrancy.storage.SubtleLightStorage
import org.joml.Matrix4f
import java.util.Optional
import java.util.OptionalDouble
import kotlin.math.max

object Vibrancy : ClientModInitializer {
    const val MOD_ID = "vibrancy"

    @JvmStatic
    fun id(path: String) = Identifier.fromNamespaceAndPath(MOD_ID, path)

    @JvmField
    val transmissionAtlasLocation = id("textures/atlas/blocks/transmission.png")
    @JvmField
    val transmissionAtlasId = id("blocks/transmission")
    @JvmField
    val materialAtlasLocation = id("textures/atlas/blocks/material.png")
    @JvmField
    val materialAtlasId = id("blocks/material")

    @JvmField
    val debugReloadSelectedLight = KeyMappingHelper.registerKeyMapping(KeyMapping(
        "key.vibrancy.debug.reload_selected_light",
        InputConstants.KEY_F8,
        KeyMapping.Category.DEBUG
    ))

    @JvmField
    val solidPasses = listOf(DefaultTerrainRenderPasses.SOLID, DefaultTerrainRenderPasses.CUTOUT)
    @JvmField
    val translucentPasses = listOf(DefaultTerrainRenderPasses.TRANSLUCENT)

    @JvmField
    var sectionsChangedThisFrame = 0
    var sectionsChangedLastFrame = 0
        private set
    @JvmField
    var drawCallsThisFrame = 0

    @JvmField
    val debugInfo: ResourceKey<DebugScreenEntry> = ResourceKey.create(ClientRegistries.DEBUG_SCREEN_ENTRY, id("info"))

    /** Null until a level is loaded. */
    val sectionManager: RenderSectionManager?
        get() = (SodiumWorldRenderer.instanceNullable() as SodiumWorldRendererAccessor?)?.`vibrancy$renderSectionManager`()

    /** Same layout as the block atlas, but with what light passing through a block is multiplied by. */
    val transmissionAtlas: TextureAtlas
        get() = Minecraft.getInstance().atlasManager.getAtlasOrThrow(transmissionAtlasId)

    private var frame: LightFrame? = null
    /** What the translucent half of this frame is drawn with, see [beginTranslucent]. */
    private var translucentPass: RenderPass? = null

    @JvmStatic
    fun RenderSection.isVisible(viewport: Viewport?): Boolean {
        val tree = (sectionManager as RenderSectionManagerAccessor?)?.`vibrancy$renderTree`() ?: return false
        return !isInvisible && (viewport?.isBoxVisible(centerX, centerY, centerZ) ?: true) && tree.tree.isSectionPresent(chunkX, chunkY, chunkZ)
    }

    @JvmStatic
    fun SpriteContents.copyWithName(name: Identifier) =
        copyWithImage(name, FrameSize(width(), height()), (this as SpriteContentsAccessor).`vibrancy$originalImage`())

    /**
     * An overlay goes where the main sprite is, so it has to be as large. Overlays are drawn for the game's own textures, and
     * resource packs can have larger ones. Closes the old contents if it returns new ones.
     */
    @JvmStatic
    fun SpriteContents.scaledTo(width: Int, height: Int): SpriteContents {
        if (width() == width && height() == height) {
            return this
        }

        val image = (this as SpriteContentsAccessor).`vibrancy$originalImage`()
        val scaled = SpriteScaling.scale(image, width(), height(), width, height)
        return copyWithImage(name(), FrameSize(width, height), scaled).also { close() }
    }

    private fun SpriteContents.copyWithImage(name: Identifier, size: FrameSize, image: NativeImage): SpriteContents {
        this as SpriteContentsAccessor

        return SpriteContents(name, size, image).also {
            it as SpriteContentsExt

            `vibrancy$animatedTexture`()?.let { animation ->
                animation as AnimatedTextureAccessor
                it.`vibrancy$animatedTexture`(AnimatedTextureAccessor.`vibrancy$init`(
                    it,
                    animation.frames,
                    animation.`vibrancy$frameRowSize`(),
                    animation.`vibrancy$interpolateFrames`()
                ))
            }
        }
    }

    @JvmStatic
    fun getMissingSpriteForOverlay(overlayType: String, mainSprite: TextureAtlasSprite, name: Identifier): SpriteContents {
        return when (overlayType) {
            "transmission" -> mainSprite.contents().copyWithName(name)
            "material" -> SpriteContents(
                name,
                FrameSize(mainSprite.contents().width(), mainSprite.contents().height()),
                NativeImage(mainSprite.contents().width(), mainSprite.contents().height(), true)
            )
            else -> throw IllegalArgumentException(overlayType)
        }
    }

    @JvmStatic
    fun getBlockLightAt(pos: BlockPos): RaytracedLight? {
        val region = sectionManager?.regions?.getForChunk(pos.x shr 4, pos.y shr 4, pos.z shr 4) ?: return null
        return (region as RenderRegionExt).`vibrancy$getBlockLightStorage`().raytracedLights[pos]
    }

    @JvmStatic
    fun allBlockLightStorages(): List<BlockLightStorage> =
        sectionManager?.regions?.loadedRegions?.map { (it as RenderRegionExt).`vibrancy$getBlockLightStorage`() } ?: listOf()

    @JvmStatic
    fun onSectionAdded(section: RenderSection) {
        sectionsChangedThisFrame++
        invalidateLightsNear(section)
    }

    @JvmStatic
    fun onSectionChanged(section: RenderSection) {
        sectionsChangedThisFrame++
        (section.region as RenderRegionExt?)?.let {
            it.`vibrancy$onGeometryChanged`()
            it.`vibrancy$getBlockLightStorage`().updateLights(section)
        }

        invalidateLightsNear(section)
    }

    /** Lights reach at most one section further than their own, so only regions that contain neighbours are looked at. */
    private fun invalidateLightsNear(section: RenderSection) {
        val regions = sectionManager?.regions ?: return
        val seen = mutableListOf<RenderRegion>()

        SubtleLightStorage.forEachNeighbor(section.position) { pos ->
            val region = regions.getForChunk(pos.x, pos.y, pos.z)

            if (region != null && region !in seen) {
                seen.add(region)
                (region as RenderRegionExt).`vibrancy$getBlockLightStorage`().invalidateNear(section)
            }
        }
    }

    private fun createFrame(state: LevelRenderState): LightFrame {
        val camera = state.cameraRenderState
        val target = Minecraft.getInstance().gameRenderer.mainRenderTarget()

        return LightFrame(
            CameraTransform(camera.pos.x, camera.pos.y, camera.pos.z),
            (camera.cullFrustum as ViewportProvider).`sodium$createViewport`(),
            camera.projectionMatrix.mul(camera.viewRotationMatrix, Matrix4f()),
            target.width,
            target.height,
            state.gameTime,
            Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        )
    }

    private fun extractEntities(camera: Vec3) {
        if (!VibrancySettings.enabled) {
            return
        }

        val skyDistance = if (SkyLight.isRendered) VibrancySettings.skyLightEntityShadowDistance else 0
        val blockLightDistance = if (BlockLightRenderer.visible.isEmpty()) 0 else VibrancySettings.entityShadowDistance + RaytracedLight.MAX_LIGHT_RADIUS

        EntityGeometry.extract(camera, max(skyDistance, blockLightDistance), if (EntityIllumination.isActive) EntityIllumination.DISTANCE else 0) {
            it.distanceToSqr(camera) <= skyDistance * skyDistance || BlockLightRenderer.reaches(it)
        }
    }

    /** Lets go of all that is worked out from the level again once it is needed. Does nothing if it already has. */
    private fun stop() {
        AmbientLight.stop()
        BlockLightRenderer.stop()
        EntityShadowMaps.close()
        EntityGeometry.stop()
        SubtleLightStorage.stop()
        SkyLight.stop()
        SurfaceShading.close()
    }

    /** Everything that needs render passes of its own. */
    private fun prepare(state: LevelRenderState) {
        frame = null
        val sectionManager = sectionManager

        if (!VibrancySettings.enabled || sectionManager == null) {
            stop()
            return
        }

        val frame = createFrame(state)

        EntityGeometry.build()
        BlockLightRenderer.prepare(frame)

        if (VibrancySettings.subtleLightsEnabled) {
            SubtleLightStorage.prepare(frame)
        }

        SkyLight.prepare(frame)
        SurfaceShading.prepare()
        AmbientLight.prepare(frame, sectionManager)
        QuadIndices.upload()
        this.frame = frame
    }

    private fun bindSodiumUniforms(pass: RenderPass) {
        val uniforms = (SodiumWorldRenderer.instance() as SodiumWorldRendererAccessor).`vibrancy$uniformBufferManager`()

        pass.setUniform("u_Globals", uniforms.uniformBuffer)
        pass.setUniform("u_SectionTimeInfo", uniforms.sectionTimeInfo)
    }

    /** Lights the terrain that was just drawn. */
    private fun renderTerrain(pass: RenderPass, translucent: Boolean) {
        val frame = frame ?: return

        if (translucent && !VibrancySettings.translucentLightEnabled) {
            return
        }

        bindSodiumUniforms(pass)
        BlockLightRenderer.render(pass, frame, translucent)

        if (VibrancySettings.subtleLightsEnabled) {
            SubtleLightStorage.render(pass, frame, translucent)
        }

        SkyLight.render(pass, frame, translucent)
    }

    private fun renderEntities(pass: RenderPass, translucent: Boolean) {
        val frame = frame ?: return

        bindSodiumUniforms(pass)
        BlockLightRenderer.renderEntities(pass, frame, translucent)
        SkyLight.renderEntities(pass, frame, translucent)
        EntityIllumination.render(pass, translucent)
    }

    /**
     * With improved transparency the game blends all translucent surfaces at once and never writes their depth, so there is
     * no point in between where they could be lit one after the other. The nearest of them are lit afterwards instead.
     */
    @JvmStatic
    fun renderAfterImprovedTransparency(target: RenderTarget, waterMask: GpuTextureView) {
        val frame = frame

        if (frame != null) {
            RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                { "Light on translucent surfaces" },
                RenderPassLayouts.COLOR_DEPTH,
                target.colorTextureView!!,
                Optional.empty(),
                target.depthTextureView!!,
                OptionalDouble.empty()
            ).use { pass ->
                pass.setUniform("WaterMaskSampler", waterMask, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST))
                bindSodiumUniforms(pass)
                TranslucentDepth.render(pass, frame)
                renderTerrain(pass, true)
                renderEntities(pass, true)
            }
        }

        endFrame()
    }

    /**
     * Fabric's events keep handing out the pass that the frame began with. Another mod may have closed that one before the
     * translucent half to copy the scene, as LiteLights does, so this goes by the pass that the game itself draws with.
     */
    @JvmStatic
    fun beginTranslucent(pass: RenderPass) {
        translucentPass = pass
    }

    private fun endFrame() {
        EntityGeometry.endFrame()
        frame = null
        translucentPass = null
    }

    override fun onInitializeClient() {
        VibrancyConfig.init()
        Registry.register(BuiltInClientRegistries.DEBUG_SCREEN_ENTRY, debugInfo, VibrancyDebugInfo)

        LevelRenderEvents.END_EXTRACTION.register {
            extractEntities(it.camera().position())
        }
        LevelRenderEvents.BEFORE_RENDER_PASS.register {
            drawCallsThisFrame = 0
            prepare(it.levelState())
        }
        LevelRenderEvents.AFTER_OPAQUE_TERRAIN.register {
            renderTerrain(it.renderPass(), false)
        }
        LevelRenderEvents.AFTER_SOLID_FEATURES.register {
            renderEntities(it.renderPass(), false)
        }
        LevelRenderEvents.AFTER_TRANSLUCENT_FEATURES.register {
            if (it.oitStage() == null) {
                renderEntities(translucentPass ?: it.renderPass(), true)
            }
        }
        LevelRenderEvents.AFTER_TRANSLUCENT_TERRAIN.register {
            if (it.oitStage() == null) {
                renderTerrain(translucentPass ?: it.renderPass(), true)
            }
        }
        LevelRenderEvents.AFTER_RENDER_PASS.register {
            // otherwise the frame goes on in renderAfterImprovedTransparency
            if (!Minecraft.getInstance().gameRenderer.useImprovedTransparency()) {
                endFrame()
            }

            sectionsChangedLastFrame = sectionsChangedThisFrame
            sectionsChangedThisFrame = 0
        }

        ClientTickEvents.END_CLIENT_TICK.register {
            VibrancyDebugInfo.handleInput()

            // no frames are prepared in the menu, and the level that was left can't be freed as long as something holds it
            if (it.level == null) {
                stop()
            }
        }

        ClientLifecycleEvents.CLIENT_STOPPING.register {
            BlockLightRenderer.close()
            SkyLight.shadows.close()
            EntityGeometry.close()
            SubtleLightAtlas.close()
            AmbientLight.stop()
            SurfaceShading.close()
        }

        CommonLifecycleEvents.TAGS_LOADED.register { _, _ ->
            // also called on the server's thread in singleplayer
            Minecraft.getInstance().execute(BlockLightInfoLoader::onTagsLoaded)
        }

        RayTracing.init()

        val resources = ResourceLoader.get(PackType.CLIENT_RESOURCES)
        resources.registerReloadListener(id("block_lights"), BlockLightInfoLoader.INSTANCE)
        resources.registerReloadListener(id("sky_lights"), SkyLightInfoLoader.INSTANCE)
        resources.registerReloadListener(id("entity_materials"), EntityMaterials)
        resources.registerReloadListener(id("surfaces"), SurfaceFiles)
        resources.registerReloadListener(id("retry_shaders"), ResourceManagerReloadListener {
            LightPipelines.retry()
            EntityGeometry.retry()
            AmbientTerrain.retry()
            SurfaceShading.retry()
        })
        resources.addListenerOrdering(ResourceReloaderKeys.Client.SHADERS, id("retry_shaders"))
    }
}
