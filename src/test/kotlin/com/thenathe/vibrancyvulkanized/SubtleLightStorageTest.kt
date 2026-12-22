package com.thenathe.vibrancyvulkanized

import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion
import net.minecraft.core.SectionPos
import net.typho.vibrancy.storage.SubtleLightStorage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SubtleLightStorageTest {
    @Test
    fun `sections exist only while a light is in or next to them`() {
        val a = SectionPos.of(0, 0, 0)
        val b = SectionPos.of(-2, 0, 0)

        SubtleLightStorage.setHasLights(a, true)
        assertEquals(27, SubtleLightStorage.sections.size)

        SubtleLightStorage.setHasLights(b, true)
        assertEquals(27 + 18, SubtleLightStorage.sections.size)

        SubtleLightStorage.setHasLights(a, false)
        assertEquals(27, SubtleLightStorage.sections.size)
        assertTrue(SubtleLightStorage.sections.containsKey(SectionPos.asLong(-1, 0, 0)))
        assertFalse(SubtleLightStorage.sections.containsKey(SectionPos.asLong(1, 0, 0)))

        SubtleLightStorage.onSectionRemoved(b)
        assertTrue(SubtleLightStorage.sections.isEmpty())
    }

    @Test
    fun `a section without lights that is loaded again is lit by those next to it`() {
        val lamp = SectionPos.of(8, 0, 0)
        val neighbor = SectionPos.of(9, 0, 0)

        SubtleLightStorage.setHasLights(lamp, true)
        SubtleLightStorage.onSectionRemoved(neighbor)
        assertFalse(SubtleLightStorage.sections.containsKey(neighbor.asLong()))

        SubtleLightStorage.setHasLights(neighbor, false)
        assertTrue(SubtleLightStorage.sections.containsKey(neighbor.asLong()))

        SubtleLightStorage.setHasLights(SectionPos.of(11, 0, 0), false)
        assertEquals(27, SubtleLightStorage.sections.size)

        SubtleLightStorage.onSectionRemoved(lamp)
        assertTrue(SubtleLightStorage.sections.isEmpty())
    }

    @Test
    fun `nothing is left around a region that is removed`() {
        // at its border, so that nine of the sections it shines into are in regions that don't exist
        SubtleLightStorage.setHasLights(SectionPos.of(0, 1, 1), true)
        assertEquals(27, SubtleLightStorage.sections.size)

        SubtleLightStorage.onRegionRemoved(RenderRegion(0, 0, 0, null))
        assertTrue(SubtleLightStorage.sections.isEmpty())
    }
}
