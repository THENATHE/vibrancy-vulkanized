package com.thenathe.vibrancyvulkanized

import com.thenathe.vibrancyvulkanized.render.LightLimit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LightLimitTest {
    @Test
    fun `nothing fades below the limit`() {
        assertEquals(1f, LightLimit.target(399, 400, 400))
        assertEquals(1f, LightLimit.target(0, 1, 1))
    }

    @Test
    fun `only the last lights fade above it, down to nothing`() {
        assertEquals(1f, LightLimit.target(350, 500, 400))
        assertTrue(LightLimit.target(399, 500, 400) < 0.05f)
        assertEquals(0f, LightLimit.target(400, 500, 400))

        val fades = (0..400).map { LightLimit.target(it, 500, 400) }
        assertEquals(fades.sortedDescending(), fades)
    }

    @Test
    fun `the nearest light is there at a limit of one`() {
        assertTrue(LightLimit.target(0, 10, 1) > 0.5f)
    }

    @Test
    fun `it stops at the target`() {
        assertEquals(0.5f, LightLimit.approach(0f, 0.5f, 10f))
        assertEquals(0.5f, LightLimit.approach(1f, 0.5f, 10f))
        assertEquals(0.2f, LightLimit.approach(0f, 1f, 0.1f), 1e-5f)
    }
}
