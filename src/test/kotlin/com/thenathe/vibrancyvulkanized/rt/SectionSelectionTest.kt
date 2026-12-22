package com.thenathe.vibrancyvulkanized.rt

import net.minecraft.core.SectionPos
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SectionSelectionTest {
    private val height = -4..19

    @Test
    fun `a small light in the middle only needs its own section`() {
        assertArrayEquals(longArrayOf(SectionPos.asLong(0, 0, 0)), SectionSelection.reached(8.0, 8.0, 8.0, 7.5, height))
    }

    @Test
    fun `sections are found below zero`() {
        val reached = SectionSelection.reached(-8.0, -56.0, -8.0, 9.0, height).toSet()

        assertTrue(SectionPos.asLong(-1, -4, -1) in reached)
        assertTrue(SectionPos.asLong(0, -4, -1) in reached)
        assertTrue(SectionPos.asLong(-2, -4, -1) in reached)
        // only its corner is within a box of that size, but not within the radius
        assertFalse(SectionPos.asLong(0, -3, 0) in reached)
    }

    @Test
    fun `sections outside of the world are left out`() {
        val reached = SectionSelection.reached(8.0, -64.0, 8.0, 16.0, height)

        assertTrue(reached.all { SectionPos.y(it) in height })
        assertTrue(reached.isNotEmpty())
        assertEquals(0, SectionSelection.reached(8.0, -100.0, 8.0, 16.0, height).size)
    }

    @Test
    fun `lights share sections and stop at the first that does not fit`() {
        val lights = listOf(longArrayOf(1, 2), longArrayOf(2, 3), longArrayOf(4, 5, 6), longArrayOf(1))

        val all = SectionSelection.choose(lights, 6)
        assertEquals(4, all.lights)
        assertEquals(6, all.sections.size)

        val some = SectionSelection.choose(lights, 5)
        assertEquals(2, some.lights)
        assertEquals(setOf(1L, 2L, 3L), some.sections.toSet())

        assertEquals(0, SectionSelection.choose(lights, 1).lights)
        assertEquals(0, SectionSelection.choose(listOf(), 5).lights)
    }

    @Test
    fun `what is around the camera is chosen without any light`() {
        val around = SectionSelection.around(SectionPos.of(2, -4, 0), 2, 1, height)

        // one layer is below the world
        assertEquals(5 * 5 * 2, around.size)
        assertTrue(SectionPos.asLong(0, -3, -2) in around.toSet())

        val chosen = SectionSelection.choose(listOf(longArrayOf(around[0]), longArrayOf(1)), 0, around)
        assertEquals(1, chosen.lights)
        assertEquals(around.toSet(), chosen.sections.toSet())
    }
}
