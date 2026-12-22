package com.thenathe.vibrancyvulkanized.rt

import com.thenathe.vibrancyvulkanized.render.CubeShadowProjection
import it.unimi.dsi.fastutil.longs.LongArrayList
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import it.unimi.dsi.fastutil.longs.LongSet
import net.minecraft.core.SectionPos
import kotlin.math.floor

/** Which chunk sections have to be in the acceleration structure. Sections are packed like in [SectionPos.asLong]. */
internal object SectionSelection {
    /** [sections] is what the first [lights] lights reach together. */
    class Selection(val lights: Int, val sections: LongSet)

    /** Every section with a point closer to the light than its [radius], as nothing further away can cast a visible shadow. */
    fun reached(x: Double, y: Double, z: Double, radius: Double, sectionsY: IntRange): LongArray {
        val reached = LongArrayList()

        for (sectionX in section(x - radius)..section(x + radius)) {
            for (sectionY in section(y - radius).coerceAtLeast(sectionsY.first)..section(y + radius).coerceAtMost(sectionsY.last)) {
                for (sectionZ in section(z - radius)..section(z + radius)) {
                    val minX = sectionX * 16 - x
                    val minY = sectionY * 16 - y
                    val minZ = sectionZ * 16 - z

                    if (CubeShadowProjection.isInRadius(radius, minX, minY, minZ, minX + 16, minY + 16, minZ + 16)) {
                        reached.add(SectionPos.asLong(sectionX, sectionY, sectionZ))
                    }
                }
            }
        }

        return reached.toLongArray()
    }

    /**
     * Takes lights in the order given for as long as all of their sections fit into [limit]. Stops at the first that
     * doesn't fit, so that the outcome doesn't jump around as the camera moves.
     */
    fun choose(reachedByLight: List<LongArray>, limit: Int): Selection {
        val sections = LongOpenHashSet()

        reachedByLight.forEachIndexed { index, reached ->
            if (sections.size + reached.count { !sections.contains(it) } > limit) {
                return Selection(index, sections)
            }

            reached.forEach(sections::add)
        }

        return Selection(reachedByLight.size, sections)
    }

    private fun section(coordinate: Double) = floor(coordinate / 16).toInt()
}
