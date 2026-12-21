package net.typho.vibrancy.storage

import com.thenathe.vibrancyvulkanized.render.BlockLightRenderer
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.state.BlockState
import net.typho.vibrancy.BlockLightType

/** The raytraced lights in a region. Subtle lights are in [SubtleLightStorage], as they reach into neighbouring sections. */
class BlockLightStorage(
    @JvmField
    val region: RenderRegion
) : AutoCloseable {
    @JvmField
    val raytracedLights = mutableMapOf<BlockPos, RaytracedLight>()

    override fun close() {
        raytracedLights.values.forEach { it.close() }
        raytracedLights.clear()
        SubtleLightStorage.onRegionRemoved(region)
    }

    /** Called for the sections in this region. */
    fun updateLights(section: RenderSection) {
        val old = takeLights(section)
        val level = Minecraft.getInstance().level ?: return

        // might've added, removed, or not changed lights, so check them all
        val lights = mutableListOf<Pair<BlockPos, BlockState>>()
        var hasSubtleLights = false
        val registry = BlockLightType.Raytraced.registry
        val subtleRegistry = BlockLightType.Subtle.registry
        val chunk = level.getChunk(section.chunkX, section.chunkZ)
        val yIndex = chunk.getSectionIndexFromSectionY(section.chunkY)

        if (yIndex in chunk.sections.indices) {
            val chunkSection = chunk.getSection(yIndex)

            // the palette can still list blocks that are no longer there
            val maybeRaytraced = chunkSection.maybeHas(registry::containsKey)
            val maybeSubtle = chunkSection.maybeHas(subtleRegistry::containsKey)

            if (maybeRaytraced || maybeSubtle) {
                repeat(16) { x ->
                    repeat(16) { y ->
                        repeat(16) { z ->
                            val state = chunkSection.getBlockState(x, y, z)

                            if (maybeRaytraced && registry.containsKey(state)) {
                                lights.add(BlockPos(x + section.originX, y + section.originY, z + section.originZ) to state)
                            }

                            hasSubtleLights = hasSubtleLights || subtleRegistry.containsKey(state)
                        }
                    }
                }
            }
        }

        for ((pos, state) in lights) {
            val info = registry[state] ?: continue
            val oldLight = old[pos]

            raytracedLights[pos] = if (oldLight?.state == state && oldLight.info == info) {
                old.remove(pos)
                oldLight
            } else RaytracedLight(pos, state, info)
        }

        old.values.forEach { it.close() }
        SubtleLightStorage.setHasLights(section.position, hasSubtleLights)
    }

    /** Called for sections in this region and next to it. */
    fun invalidateNear(section: RenderSection) {
        for (light in raytracedLights.values) {
            if (light.reaches(section)) {
                light.collectDirty = true
                BlockLightRenderer.shadows.invalidate(light)
            }
        }
    }

    fun onSectionRemoved(section: RenderSection) {
        takeLights(section).values.forEach { it.close() }
        SubtleLightStorage.onSectionRemoved(section.position)
    }

    private fun takeLights(section: RenderSection): MutableMap<BlockPos, RaytracedLight> {
        val taken = mutableMapOf<BlockPos, RaytracedLight>()

        raytracedLights.values.removeIf { light ->
            if (light.pos.x shr 4 == section.chunkX && light.pos.y shr 4 == section.chunkY && light.pos.z shr 4 == section.chunkZ) {
                taken[light.pos] = light
                true
            } else {
                false
            }
        }

        return taken
    }
}
