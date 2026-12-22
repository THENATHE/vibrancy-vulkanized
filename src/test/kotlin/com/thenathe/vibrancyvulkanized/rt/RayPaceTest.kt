package com.thenathe.vibrancyvulkanized.rt

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RayPaceTest {
    private fun paceOf(nanosecondsPerRay: Double) = RayPace().apply { repeat(200) { measured(100_000 * nanosecondsPerRay, 100_000) } }

    @Test
    fun `slow and fast cards spend the same time`() {
        for (speed in listOf(3.0, 30.0)) {
            val pace = paceOf(speed)
            assertEquals(2.0, pace.rays(1 / 60f, RayPace.Effort.NORMAL) * speed / 1e6, 0.05)
            assertEquals(4.0, pace.rays(1 / 60f, RayPace.Effort.URGENT) * speed / 1e6, 0.2)
        }
    }

    @Test
    fun `a long frame doesn't lead to a longer one`() {
        val pace = paceOf(10.0)
        assertEquals(pace.rays(0.05f, RayPace.Effort.NORMAL), pace.rays(0.5f, RayPace.Effort.NORMAL))
    }

    @Test
    fun `few rays say nothing about the speed`() {
        val pace = RayPace()
        val before = pace.nanosecondsPerRay
        pace.measured(1e6, 500)
        assertEquals(before, pace.nanosecondsPerRay)
        assertTrue(paceOf(1000.0).rays(1 / 60f, RayPace.Effort.NORMAL) > 0)
    }
}
