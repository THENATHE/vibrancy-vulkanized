package com.thenathe.vibrancyvulkanized.rt

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RayBudgetTest {
    private val distances = listOf(1.0, 4.0, 9.0, 16.0, 25.0)

    private fun share(current: Float?, wanted: Boolean, canTrace: Boolean = true, hasMap: Boolean = true, seconds: Float = 0.1f) =
        RayBudget.share(current, wanted, canTrace, hasMap, seconds)

    @Test
    fun `the nearest lights are chosen`() {
        assertEquals(2, RayBudget.count(distances, 2, 100))
        assertEquals(5, RayBudget.count(distances, 100, 100))
        assertEquals(0, RayBudget.count(listOf(), 8, 100))
    }

    @Test
    fun `lights further away than the distance are left out`() {
        assertEquals(3, RayBudget.count(distances, 100, 3))
        assertEquals(2, RayBudget.count(distances, 2, 3))
        assertEquals(0, RayBudget.count(distances, 100, 0))
    }

    @Test
    fun `a light changes over half a second`() {
        assertEquals(0.2f, share(0f, wanted = true), 1e-5f)
        assertEquals(0.8f, share(1f, wanted = false), 1e-5f)

        var share = 1f
        repeat(6) { share = share(share, wanted = false) }
        assertEquals(0f, share)
    }

    @Test
    fun `a light that comes into view doesn't change`() {
        assertEquals(1f, share(null, wanted = true))
        assertEquals(0f, share(null, wanted = false))
    }

    @Test
    fun `a light is never without shadows it can use`() {
        assertEquals(0f, share(1f, wanted = true, canTrace = false))
        assertEquals(1f, share(1f, wanted = false, hasMap = false))
        assertEquals(1f, share(null, wanted = false, hasMap = false))
        assertTrue(share(0.5f, wanted = false, seconds = 10f) == 0f)
    }
}
