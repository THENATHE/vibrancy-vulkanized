package com.thenathe.vibrancyvulkanized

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
}
