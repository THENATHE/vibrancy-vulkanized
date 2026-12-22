package net.typho.vibrancy.storage

import com.mojang.blaze3d.vertex.VertexFormat
import com.mojang.renderpearl.api.commands.RenderPass
import com.thenathe.vibrancyvulkanized.VibrancySettings
import com.thenathe.vibrancyvulkanized.render.BlockLightRenderer
import com.thenathe.vibrancyvulkanized.render.CubeShadowProjection
import com.thenathe.vibrancyvulkanized.render.DrawList
import com.thenathe.vibrancyvulkanized.render.EntityGeometry
import com.thenathe.vibrancyvulkanized.render.EntityShadowMaps
import com.thenathe.vibrancyvulkanized.render.LightFrame
import com.thenathe.vibrancyvulkanized.render.LightLimit
import com.thenathe.vibrancyvulkanized.render.LightPipelines
import com.thenathe.vibrancyvulkanized.render.LightShadowProvider
import com.thenathe.vibrancyvulkanized.render.PushConstants
import com.thenathe.vibrancyvulkanized.render.QuadDraws
import com.thenathe.vibrancyvulkanized.render.ScissorRect
import com.thenathe.vibrancyvulkanized.rt.RayBudget
import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing
import net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer
import net.caffeinemc.mods.sodium.client.render.chunk.LocalSectionIndex
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataUnsafe
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.world.level.block.state.BlockState
import net.typho.vibrancy.BlockLightType
import net.typho.vibrancy.Vibrancy
import net.typho.vibrancy.Vibrancy.isVisible
import net.typho.vibrancy.ext.RenderRegionExt
import net.typho.vibrancy.ext.SpriteContentsExt
import net.typho.vibrancy.mixin.collection.RenderRegionAccessor
import org.joml.Vector3f
import kotlin.math.ceil
import kotlin.math.floor

open class RaytracedLight(
    @JvmField
    val pos: BlockPos,
    @JvmField
    val state: BlockState,
    @JvmField
    val info: BlockLightType.Raytraced.Info
) : AutoCloseable {
    companion object {
        /**
         * The farthest a light can be set to reach, in blocks. That is the width of a section, so a light only ever touches its
         * own section and those next to it, and nothing further away is searched for geometry, entities or changed blocks.
         */
        const val MAX_LIGHT_RADIUS = 16

        var count = 0
            private set
    }

    // debug info
    @JvmField
    var numCollects = 0
    @JvmField
    var numUpdates = 0

    /** Set when sections were added, removed or rebuilt nearby. */
    @JvmField
    var collectDirty = true

    @JvmField
    val x = pos.x + info.offset.x().toDouble()
    @JvmField
    val y = pos.y + info.offset.y().toDouble()
    @JvmField
    val z = pos.z + info.offset.z().toDouble()

    @JvmField
    var distanceSquared = 0.0

    /** Below 1 for the furthest lights when there are too many, see [LightLimit]. */
    var limitFade = 1f
        private set
    private var lastVisible = Long.MIN_VALUE

    /** Set every frame, see [RayBudget]. */
    var wantsRays = false
    /** How much of the light has ray traced shadows, the rest uses its shadow map. Null if it just came into view. */
    var tracedShare: Float? = null

    /** Null while no entity casts a shadow from this light. */
    var entityShadows: EntityShadowMaps.Row? = null

    var animatedTextures: Collection<TextureAtlasSprite> = listOf()
        protected set
    var animatedCutout = false
        protected set
    var sections: Map<RenderRegion, List<RenderSection>> = mapOf()
        protected set
    /** The same as [sections], for going through all of them. */
    private var allSections: List<RenderSection> = listOf()
    private val draws = mutableListOf<RegionDraws>()

    init {
        count++
    }

    override fun close() {
        count--
        BlockLightRenderer.release(this)
        closeDraws()
    }

    private class RegionDraws(
        val region: RenderRegion,
        val version: Int,
        val solid: DrawList?,
        val translucent: DrawList?
    )

    private fun closeDraws() {
        draws.forEach {
            it.solid?.close()
            it.translucent?.close()
        }
        draws.clear()
        hasTranslucentDraws = false
    }

    fun updateDistance(camera: CameraTransform) {
        distanceSquared = Mth.square(x - camera.x) + Mth.square(y - camera.y) + Mth.square(z - camera.z)
    }

    /** [frame] counts up by one with every frame. A light that just came into view doesn't have to fade in. */
    fun updateLimitFade(target: Float, frame: Long, seconds: Float) {
        if (lastVisible == frame - 1) {
            limitFade = LightLimit.approach(limitFade, target, seconds)
        } else {
            limitFade = target
            tracedShare = null
        }

        lastVisible = frame
    }

    fun isCulled(viewport: Viewport) = allSections.none { it.isVisible(viewport) }

    /** Whether any part of a section can be lit. Sections keep a block of slack for models that reach out of them. */
    fun reaches(section: RenderSection) = CubeShadowProjection.isInRadius(
        info.radius.toDouble(),
        section.originX - 1 - x,
        section.originY - 1 - y,
        section.originZ - 1 - z,
        section.originX + 17 - x,
        section.originY + 17 - y,
        section.originZ + 17 - z
    )

    fun collect() {
        val sectionManager = Vibrancy.sectionManager ?: return
        val textures = mutableMapOf<TextureAtlasSprite, Boolean>()
        val sections = mutableMapOf<RenderRegion, MutableList<RenderSection>>()

        val radius = ceil(info.radius).toInt() + 1
        for (x in ((pos.x - radius) shr 4)..((pos.x + radius) shr 4)) {
            for (y in ((pos.y - radius) shr 4)..((pos.y + radius) shr 4)) {
                for (z in ((pos.z - radius) shr 4)..((pos.z + radius) shr 4)) {
                    val region = sectionManager.regions.getForChunk(x, y, z) ?: continue
                    val section = (region as RenderRegionAccessor).`vibrancy$sections`()[LocalSectionIndex.pack(x, y, z)] ?: continue

                    if (reaches(section)) {
                        sections.computeIfAbsent(region) { mutableListOf() }.add(section)
                    }
                }
            }
        }

        this.sections = sections
        allSections = sections.values.flatten()

        sections.forEach { (region, sections) ->
            sections.forEach { section ->
                region.getAnimatedSprites(section.sectionIndex)?.forEach { sprite ->
                    if ((sprite.contents() as SpriteContentsExt).`vibrancy$isMeaningfullyAnimated`()) {
                        textures[sprite] = sprite.contents().transparency().hasTranslucent()
                    }
                }
            }
        }

        animatedCutout = textures.containsValue(false)
        animatedTextures = if (textures.isEmpty()) listOf() else {
            val transmissionAtlas = Vibrancy.transmissionAtlas
            textures.keys.map { transmissionAtlas.getSprite(it.contents().name()) }
        }

        closeDraws()
        collectDirty = false
        numCollects++
    }

    /** Draw lists point into Sodium's buffers, so they are rebuilt whenever something in those moved. */
    fun prepareDraws() {
        if (draws.size == sections.size && draws.all { it.version == (it.region as RenderRegionExt).`vibrancy$getGeometryVersion`() }) {
            return
        }

        closeDraws()

        sections.forEach { (region, sections) ->
            // faces pointing away from the light can't be lit, unless it shines through them
            val solid = collectDraws(region, sections, Vibrancy.solidPasses) {
                DefaultChunkRenderer.getVisibleFaces(pos.x, pos.y, pos.z, it.chunkX, it.chunkY, it.chunkZ)
            }
            val translucent = collectDraws(region, sections, Vibrancy.translucentPasses) { ModelQuadFacing.ALL }

            draws.add(RegionDraws(region, (region as RenderRegionExt).`vibrancy$getGeometryVersion`(), solid, translucent))
        }

        hasTranslucentDraws = draws.any { it.translucent != null }
    }

    private inline fun collectDraws(
        region: RenderRegion,
        sections: List<RenderSection>,
        passes: List<TerrainRenderPass>,
        facings: (RenderSection) -> Int
    ): DrawList? {
        for (pass in passes) {
            val storage = region.getStorage(pass) ?: continue

            for (section in sections) {
                val pMeshData = storage.getDataPointer(section.sectionIndex)
                val mask = SectionRenderDataUnsafe.getSliceMask(pMeshData) and facings(section)

                if (mask != 0) {
                    DrawList.Builder.add(pMeshData, mask)
                }
            }
        }

        return DrawList.Builder.build()
    }

    /** Colour for this frame, flickering lights change it a little over time. */
    private fun color(frame: LightFrame, share: Float): Vector3f {
        var brightness = VibrancySettings.raytracedLightBrightness * limitFade * share

        if (info.flicker > 0f) {
            val time = (frame.gameTime % 24000L + frame.partialTick) / 20f * 4f
            val step = floor(time)
            val noise = Mth.lerp(time - step, noise(step.toInt()), noise(step.toInt() + 1))
            brightness *= 1 + info.flicker * VibrancySettings.flickerStrength * (noise * 2 - 1)
        }

        return info.color.mul(brightness, Vector3f())
    }

    private val entityShadowRow: Float
        get() = (entityShadows?.index ?: 0).toFloat()

    private val specularStrength: Float
        get() = if (VibrancySettings.specularEnabled) VibrancySettings.specularStrength else 0f

    private fun noise(step: Int): Float {
        val hash = Mth.murmurHash3Mixer(pos.hashCode() + step * -0x61c88647)
        return (hash ushr 8) / (1 shl 24).toFloat()
    }

    private fun setScissor(pass: RenderPass, frame: LightFrame): Boolean {
        val rect = ScissorRect.aroundCube(
            frame.viewProjection,
            (x - frame.camera.x).toFloat(),
            (y - frame.camera.y).toFloat(),
            (z - frame.camera.z).toFloat(),
            info.radius,
            frame.screenWidth,
            frame.screenHeight
        ) ?: return false

        pass.enableScissor(rect.x, rect.y, rect.width, rect.height)
        return true
    }

    var hasTranslucentDraws = false
        private set

    /** [share] is how much of the light to add, the rest comes from drawing it with another provider. */
    fun render(pass: RenderPass, frame: LightFrame, shadows: LightShadowProvider, share: Float, translucent: Boolean): Boolean {
        if (!setScissor(pass, frame)) {
            return false
        }

        val flags = BlockLightRenderer.bindShadows(pass, this, shadows)
        val color = color(frame, share)

        for (draws in draws) {
            val region = draws.region
            val list = (if (translucent) draws.translucent else draws.solid) ?: continue
            val resources = region.resources ?: continue

            PushConstants.begin()
                .vec4(
                    (region.originX - frame.camera.intX).toFloat(),
                    (region.originY - frame.camera.intY).toFloat(),
                    (region.originZ - frame.camera.intZ).toFloat(),
                    info.radius
                )
                .vec4(
                    pos.x - region.originX + info.offset.x(),
                    pos.y - region.originY + info.offset.y(),
                    pos.z - region.originZ + info.offset.z(),
                    flags.toFloat()
                )
                .vec4(color.x, color.y, color.z, specularStrength)
                .vec4(frame.ageOf(region), region.id.toFloat(), VibrancySettings.specularExponent, entityShadowRow)
                .also { shadows.writeShadowData(it, this) }
                .push(pass)
            BlockLightRenderer.bindGeometry(pass, resources.geometryBuffer)
            list.draw(pass)
        }

        return true
    }

    fun renderDynamic(pass: RenderPass, frame: LightFrame, shadows: LightShadowProvider, share: Float, translucent: Boolean) {
        if (EntityGeometry.getEntries().none { isLit(it, translucent) } || !setScissor(pass, frame)) {
            return
        }

        val flags = BlockLightRenderer.bindShadows(pass, this, shadows)
        val color = color(frame, share)

        var format: VertexFormat? = null
        var isUsable = false

        for (batch in EntityGeometry.getBatches()) {
            if (batch.key.isTranslucent != translucent) {
                continue
            }

            if (batch.key.format !== format) {
                format = batch.key.format
                isUsable = EntityGeometry.usePipeline(pass, LightPipelines.blockLight(shadows, format, translucent))

                if (!isUsable && shadows !== BlockLightRenderer.getShadowMaps()) {
                    // frees what the shader reads, so the rest has to come from the shadow map, which is drawn with next
                    BlockLightRenderer.giveUpRays()
                    return
                }
            }

            if (!isUsable) {
                continue
            }

            for (part in 0 until batch.size()) {
                if (isLit(batch.entry(part), translucent)) {
                    batch.collect(part)
                }
            }

            if (!QuadDraws.isEmpty()) {
                PushConstants.begin()
                    .vec4(0f, 0f, 0f, info.radius)
                    .vec4(
                        (x - frame.camera.x).toFloat(),
                        (y - frame.camera.y).toFloat(),
                        (z - frame.camera.z).toFloat(),
                        flags.toFloat()
                    )
                    .vec4(color.x, color.y, color.z, specularStrength)
                    .vec4(0f, 0f, VibrancySettings.specularExponent, entityShadowRow)
                    .also { shadows.writeShadowData(it, this) }
                    .push(pass)
                batch.bindTexture(pass)
                batch.bindMaterial(pass)
                QuadDraws.draw(pass)
            }
        }
    }

    private fun isLit(entity: EntityGeometry.Entry, translucent: Boolean) = entity.isVisible && entity.hasDraws(translucent) && entity.isReachedBy(this)
}
