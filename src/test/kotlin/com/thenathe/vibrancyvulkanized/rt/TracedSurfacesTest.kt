package com.thenathe.vibrancyvulkanized.rt

import com.thenathe.vibrancyvulkanized.ambient.VoxelSun
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TracedSurfacesTest {
    @Test
    fun `places in the table are unique within reach`() {
        val places = HashSet<Int>()

        for (x in -9..-1) {
            for (y in -4..0) {
                for (z in 20..28) {
                    assertTrue(places.add(TracedSurfaces.tableIndex(x, y, z)))
                }
            }
        }

        assertEquals(TracedSurfaces.tableIndex(1, 2, 3), TracedSurfaces.tableIndex(1 + TracedSurfaces.TABLE_PERIOD / 16, 2 - TracedSurfaces.TABLE_PERIOD / 16, 3))
    }

    @Test
    fun `no stage waits for one that comes later`() {
        for (stage in TracedSurfaces.LIGHT..TracedSurfaces.FILTER) {
            assertTrue(TracedSurfaces.requiredStage(stage) <= stage)
        }

        // rays need the last bounce everywhere, but not the pages of others
        assertEquals(TracedSurfaces.GATHER, TracedSurfaces.requiredStage(TracedSurfaces.FILTER - 1))
        assertEquals(TracedSurfaces.FILTER, TracedSurfaces.requiredStage(TracedSurfaces.FILTER))
    }

    @Test
    fun `only a sun that barely moves is blended`() {
        val sun = VoxelSun(0f, 1f, 0f, 1f, 1f, 0.8f)

        assertTrue(TracedSurfaces.isSlowChange(sun, VoxelSun(0.0872f, 0.9962f, 0f, 1f, 0.9f, 0.7f)))
        assertFalse(TracedSurfaces.isSlowChange(sun, VoxelSun(1f, 0f, 0f, 1f, 1f, 0.8f)))
        assertFalse(TracedSurfaces.isSlowChange(sun, VoxelSun(0f, 1f, 0f, 0.1f, 0.1f, 0.2f)))
        assertFalse(TracedSurfaces.isSlowChange(sun, null))
    }
}
