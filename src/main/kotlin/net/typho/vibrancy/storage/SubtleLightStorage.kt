package net.typho.vibrancy.storage

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.textures.FilterMode
import com.thenathe.vibrancyvulkanized.render.BlockLightRenderer
import com.thenathe.vibrancyvulkanized.render.LightFrame
import com.thenathe.vibrancyvulkanized.render.LightPipelines
import com.thenathe.vibrancyvulkanized.render.QuadIndices
import com.thenathe.vibrancyvulkanized.render.SubtleLightAtlas
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion
import net.minecraft.core.SectionPos

/** All sections that subtle lights shine into: the ones that have any, and the ones next to those. */
object SubtleLightStorage {
    /** Sections updated per frame, nearest first. */
    private const val UPDATES_PER_FRAME = 16

    private val emitters = LongOpenHashSet()
    @JvmField
    val sections = Long2ObjectOpenHashMap<SubtleLightSection>()

    var rendered = 0
        private set
    var updated = 0
        private set

    private var visible = listOf<SubtleLightSection>()

    fun setHasLights(pos: SectionPos, hasLights: Boolean) {
        val changed = if (hasLights) emitters.add(pos.asLong()) else emitters.remove(pos.asLong())

        // what kind of lights and where they are can change as well
        if (changed || hasLights) {
            updateAround(pos)
        } else if (!sections.containsKey(pos.asLong()) && hasEmitterAround(pos)) {
            // it was unloaded and came back, while the section with the lights stayed
            sections[pos.asLong()] = SubtleLightSection(pos)
        }
    }

    fun onSectionRemoved(pos: SectionPos) {
        if (emitters.remove(pos.asLong())) {
            updateAround(pos)
        }

        sections.remove(pos.asLong())?.close()
    }

    fun onRegionRemoved(region: RenderRegion) {
        fun isInRegion(pos: Long) =
            SectionPos.x(pos) in region.chunkX until region.chunkX + RenderRegion.REGION_WIDTH &&
                SectionPos.y(pos) in region.chunkY until region.chunkY + RenderRegion.REGION_HEIGHT &&
                SectionPos.z(pos) in region.chunkZ until region.chunkZ + RenderRegion.REGION_LENGTH

        // sections next to the region can belong to none, so nothing else would remove them
        emitters.filter(::isInRegion).forEach { onSectionRemoved(SectionPos.of(it)) }
        sections.values.removeIf { section ->
            isInRegion(section.pos.asLong()).also { if (it) section.close() }
        }
    }

    private fun updateAround(pos: SectionPos) {
        forEachNeighbor(pos) { neighbor ->
            val key = neighbor.asLong()

            if (hasEmitterAround(neighbor)) {
                sections.computeIfAbsent(key) { SubtleLightSection(neighbor) }.updateDirty = true
            } else {
                sections.remove(key)?.close()
            }
        }
    }

    private fun hasEmitterAround(pos: SectionPos): Boolean {
        var found = false
        forEachNeighbor(pos) { found = found || isEmitter(it) }
        return found
    }

    fun isEmitter(pos: SectionPos) = emitters.contains(pos.asLong())

    /** Includes [pos] itself. */
    inline fun forEachNeighbor(pos: SectionPos, action: (SectionPos) -> Unit) {
        for (x in -1..1) {
            for (y in -1..1) {
                for (z in -1..1) {
                    action(pos.offset(x, y, z))
                }
            }
        }
    }

    /** Forgets what was on screen, which would keep the level that was left in memory. */
    fun stop() {
        visible = listOf()
    }

    fun prepare(frame: LightFrame) {
        updated = 0
        visible = sections.values.filter { it.isVisible(frame.viewport) }

        visible.filter { it.updateDirty }
            .sortedBy { it.distanceSquared(frame.camera) }
            .take(UPDATES_PER_FRAME)
            .forEach {
                it.update()
                updated++
            }

        visible = visible.filter { it.tile != null }
        visible.forEach { it.prepareDraws() }
    }

    fun render(pass: RenderPass, frame: LightFrame, translucent: Boolean) {
        if (!translucent) {
            rendered = 0
        }

        if (visible.isEmpty() || !LightPipelines.use(pass, LightPipelines.subtleLight(translucent))) {
            return
        }

        BlockLightRenderer.bindTerrainTextures(pass)
        QuadIndices.bind(pass)
        var page: SubtleLightAtlas.Page? = null

        for (section in visible) {
            val tile = section.tile ?: continue

            if (tile.page !== page) {
                page = tile.page
                pass.setUniform("u_LightTex", tile.page.view, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR))
            }

            if (section.render(pass, frame, translucent) && !translucent) {
                rendered++
            }
        }
    }
}
