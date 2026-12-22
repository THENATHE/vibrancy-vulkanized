package net.typho.vibrancy.storage

import com.mojang.renderpearl.api.commands.RenderPass
import com.thenathe.vibrancyvulkanized.VibrancySettings
import com.thenathe.vibrancyvulkanized.render.DrawList
import com.thenathe.vibrancyvulkanized.render.LightFrame
import com.thenathe.vibrancyvulkanized.render.PushConstants
import com.thenathe.vibrancyvulkanized.render.SubtleLightAtlas
import net.caffeinemc.mods.sodium.client.render.chunk.LocalSectionIndex
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataUnsafe
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport
import net.minecraft.client.Minecraft
import net.minecraft.core.SectionPos
import net.minecraft.util.Mth
import net.typho.vibrancy.BlockLightType
import net.typho.vibrancy.Vibrancy
import net.typho.vibrancy.Vibrancy.isVisible
import net.typho.vibrancy.ext.RenderRegionExt
import net.typho.vibrancy.mixin.collection.RenderRegionAccessor

open class SubtleLightSection(
    @JvmField
    val pos: SectionPos
) : AutoCloseable {
    companion object {
        const val SIZE = 16 + 2 // padding

        var count = 0
            private set
    }

    /** Null as long as no light reaches the section. */
    var tile: SubtleLightAtlas.Tile? = null
        private set
    @JvmField
    var updateDirty = true

    private var section: RenderSection? = null
    private var solidDraws: DrawList? = null
    private var translucentDraws: DrawList? = null
    private var drawsVersion = 0
    private var drawsSection: RenderSection? = null

    // debug info
    @JvmField
    var numUpdates = 0

    init {
        count++
    }

    override fun close() {
        count--
        solidDraws?.close()
        translucentDraws?.close()
        solidDraws = null
        translucentDraws = null
        tile?.let { SubtleLightAtlas.free(it) }
        tile = null
    }

    private fun findSection(): RenderSection? {
        section?.let {
            if (!it.isDisposed) {
                return it
            }
        }

        val region = Vibrancy.sectionManager?.regions?.getForChunk(pos.x, pos.y, pos.z)
        section = (region as RenderRegionAccessor?)?.`vibrancy$sections`()?.get(LocalSectionIndex.pack(pos.x, pos.y, pos.z))
        return section
    }

    fun isVisible(viewport: Viewport) = findSection()?.isVisible(viewport) ?: false

    fun distanceSquared(camera: CameraTransform) =
        Mth.square(pos.minBlockX() + 8 - camera.x) + Mth.square(pos.minBlockY() + 8 - camera.y) + Mth.square(pos.minBlockZ() + 8 - camera.z)

    /** Sodium reuses the space of rebuilt sections, so this follows the region's geometry version like raytraced lights do. */
    fun prepareDraws() {
        val section = findSection() ?: return
        val version = (section.region as RenderRegionExt).`vibrancy$getGeometryVersion`()

        if (drawsSection === section && drawsVersion == version) {
            return
        }

        solidDraws?.close()
        translucentDraws?.close()
        solidDraws = collectDraws(section, Vibrancy.solidPasses)
        translucentDraws = collectDraws(section, Vibrancy.translucentPasses)
        drawsSection = section
        drawsVersion = version
    }

    private fun collectDraws(section: RenderSection, passes: List<TerrainRenderPass>): DrawList? {
        for (pass in passes) {
            val storage = section.region.getStorage(pass) ?: continue
            val pMeshData = storage.getDataPointer(section.sectionIndex)
            val mask = SectionRenderDataUnsafe.getSliceMask(pMeshData)

            if (mask != 0) {
                DrawList.Builder.add(pMeshData, mask)
            }
        }

        return DrawList.Builder.build()
    }

    fun update() {
        val level = Minecraft.getInstance().level ?: return
        val registry = BlockLightType.Subtle.registry
        SubtleLightAtlas.Grid.clear()

        SubtleLightStorage.forEachNeighbor(pos) { neighbor ->
            if (!SubtleLightStorage.isEmitter(neighbor)) {
                return@forEachNeighbor
            }

            val chunk = level.getChunk(neighbor.x, neighbor.z)
            val yIndex = chunk.getSectionIndexFromSectionY(neighbor.y)

            if (yIndex !in chunk.sections.indices) {
                return@forEachNeighbor
            }

            val blocks = chunk.getSection(yIndex)

            // The part of the neighbour that shines into this section's grid. The grid starts one block before the section, and
            // lights reach one block further than their own.
            fun range(offset: Int) = when (offset) {
                -1 -> 14..15
                1 -> 0..1
                else -> 0..15
            }

            val offsetX = neighbor.x - pos.x
            val offsetY = neighbor.y - pos.y
            val offsetZ = neighbor.z - pos.z

            for (y in range(offsetY)) {
                for (z in range(offsetZ)) {
                    for (x in range(offsetX)) {
                        val info = registry[blocks.getBlockState(x, y, z)] ?: continue
                        SubtleLightAtlas.Grid.add(x + offsetX * 16 + 1, y + offsetY * 16 + 1, z + offsetZ * 16 + 1, info.color, info.flicker)
                    }
                }
            }
        }

        if (SubtleLightAtlas.Grid.isEmpty()) {
            tile?.let { SubtleLightAtlas.free(it) }
            tile = null
        } else {
            val tile = tile ?: SubtleLightAtlas.allocate().also { tile = it }
            SubtleLightAtlas.Grid.upload(tile)
        }

        updateDirty = false
        numUpdates++
    }

    fun render(pass: RenderPass, frame: LightFrame, translucent: Boolean): Boolean {
        val tile = tile ?: return false
        val draws = (if (translucent) translucentDraws else solidDraws) ?: return false
        val region = drawsSection?.region ?: return false
        val resources = region.resources ?: return false

        PushConstants.begin()
            .vec4(
                (region.originX - frame.camera.intX).toFloat(),
                (region.originY - frame.camera.intY).toFloat(),
                (region.originZ - frame.camera.intZ).toFloat(),
                VibrancySettings.subtleLightBrightness
            )
            .vec4(tile.x.toFloat(), tile.y.toFloat(), frame.ageOf(region), region.id.toFloat())
            .vec4(
                // only for a pattern, so it doesn't matter where it starts over
                Math.floorMod(region.originX, 1024).toFloat(),
                Math.floorMod(region.originZ, 1024).toFloat(),
                (frame.gameTime % 24000L + frame.partialTick) / 20f,
                VibrancySettings.flickerStrength
            )
            .push(pass)
        pass.setVertexBuffer(0, resources.geometryBuffer.slice())
        draws.draw(pass)

        return true
    }
}
