package com.thenathe.vibrancyvulkanized.rt

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.level.BlockAndLightGetter
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.block.state.BlockState
import net.typho.vibrancy.BlockLightType

/** Finds the surfaces and lamps of sections for global illumination. Holds on to the light files of the time it was made. */
internal class SurfaceCollector {
    companion object {
        private val directions = Direction.entries

        /** Reads how much of the sky each surface gets, as the game knows it. Returns whether any of it has changed. */
        fun readSky(level: BlockAndLightGetter, origin: BlockPos, surfaces: SectionSurfaces): Boolean {
            val pos = BlockPos.MutableBlockPos()
            var hasChanged = false
            surfaces.hasSky = false

            for (surface in surfaces.surfaces) {
                pos.set(origin.x + (surface.cell and 15), origin.y + (surface.cell shr 8), origin.z + (surface.cell shr 4 and 15))

                // what lies inside of a block gets the light of that block
                if (!surface.isInside) {
                    pos.move(directions[surface.direction()])
                }

                val sky = level.getBrightness(LightLayer.SKY, pos)

                surfaces.hasSky = surfaces.hasSky || sky > 0

                if (sky != surface.sky) {
                    surface.sky = sky
                    hasChanged = true
                }
            }

            return hasChanged
        }
    }

    private val lamps = BlockLightType.Raytraced.registry
    private val glows = BlockLightType.Subtle.registry

    fun into(surfaces: SectionSurfaces.Builder) = SectionMesh.SurfaceReader { state, x, y, z, corners, uvs, tint ->
        surfaces.add(x, y, z, corners, uvs, tint, glows[state]?.color ?: 0)
    }

    /** Adds what quads can't tell, with [blocks] being where the section at [origin] was read from. */
    fun complete(blocks: BlockAndLightGetter, origin: BlockPos, builder: SectionSurfaces.Builder): SectionSurfaces {
        val pos = BlockPos.MutableBlockPos()
        var last: BlockState? = null
        var light: BlockLightType.Raytraced.Info? = null

        for (cell in 0 until SectionSurfaces.CELLS) {
            val x = cell and 15
            val y = cell shr 8
            val z = cell shr 4 and 15
            val state = blocks.getBlockState(pos.set(origin.x + x, origin.y + y, origin.z + z))

            if (state !== last) {
                last = state
                light = lamps[state]
            }

            light?.let {
                builder.addLamp(
                    SectionSurfaces.Lamp(
                        x + it.offset.x(),
                        y + it.offset.y(),
                        z + it.offset.z(),
                        it.radius,
                        it.color.x(),
                        it.color.y(),
                        it.color.z()
                    )
                )
            }
        }

        return builder.build().also { readSky(blocks, origin, it) }
    }
}
