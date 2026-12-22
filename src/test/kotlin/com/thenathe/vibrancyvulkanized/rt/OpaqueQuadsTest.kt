package com.thenathe.vibrancyvulkanized.rt

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.math.abs

class OpaqueQuadsTest {
    /** The top of a block, seen from above. [first] is the corner it starts with. */
    private fun top(x: Int, y: Float, z: Int, first: Int = 0): FloatArray {
        val corners = listOf(0 to 0, 0 to 1, 1 to 1, 1 to 0)
        return (0 until 4).flatMap { corners[(it + first) % 4].let { (dx, dz) -> listOf((x + dx).toFloat(), y, (z + dz).toFloat()) } }.toFloatArray()
    }

    private fun reversed(quad: FloatArray) = (3 downTo 0).flatMap { quad.slice(it * 3 until it * 3 + 3) }.toFloatArray()

    private fun join(quads: List<FloatArray>) = OpaqueQuads().also { quads.forEach(it::add) }.join()

    /** Twice the area as a vector, which points to where the quad is seen from. */
    private fun normal(quad: FloatArray): FloatArray {
        val a = FloatArray(3) { quad[6 + it] - quad[it] }
        val b = FloatArray(3) { quad[9 + it] - quad[3 + it] }
        return floatArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
    }

    private fun area(quad: FloatArray) = normal(quad).sumOf { abs(it).toDouble() } / 2

    @Test
    fun `flat ground becomes one quad`() {
        val quads = join((0 until 256).map { top(it % 16, 4f, it / 16, it % 4) })
        assertEquals(1, quads.size)
        assertArrayEquals(floatArrayOf(0f, 512f, 0f), normal(quads[0]), 0f)
        assertEquals(setOf(0f, 16f), (0 until 4).map { quads[0][it * 3] }.toSet())
        assertEquals(setOf(4f), (0 until 4).map { quads[0][it * 3 + 1] }.toSet())
    }

    @Test
    fun `holes and heights stay`() {
        val solid = (0 until 256).filter { it % 7 != 0 }
        val quads = join(solid.map { top(it % 16, if (it < 128) 4f else 4.5f, it / 16) })
        assertEquals(solid.size.toDouble(), quads.sumOf(::area))
        // every block is covered exactly once
        for (cell in 0 until 256) {
            val x = cell % 16 + 0.5f
            val z = cell / 16 + 0.5f
            val covering = quads.filter { quad ->
                val xs = (0 until 4).map { quad[it * 3] }
                val zs = (0 until 4).map { quad[it * 3 + 2] }
                x > xs.min() && x < xs.max() && z > zs.min() && z < zs.max()
            }
            assertEquals(if (cell in solid) 1 else 0, covering.size)
            covering.forEach { assertEquals(if (cell < 128) 4f else 4.5f, it[1]) }
        }
    }

    @Test
    fun `faces seen from different sides are not joined`() {
        val quads = join(listOf(top(0, 1f, 0), reversed(top(1, 1f, 0))))
        assertEquals(listOf(-2f, 2f), quads.map { normal(it)[1] }.sorted())
    }

    @Test
    fun `every direction keeps its side`() {
        for (axis in 0 until 3) {
            // the axes change places in a circle, which keeps the side
            val turned = { quad: FloatArray -> FloatArray(12) { quad[it / 3 * 3 + (it % 3 + axis) % 3] } }
            for (quads in listOf(listOf(top(3, 2f, 5), top(4, 2f, 5)), listOf(reversed(top(3, 2f, 5)), reversed(top(4, 2f, 5))))) {
                val expected = normal(turned(quads[0])).map { it * 2 }.toFloatArray()
                assertArrayEquals(expected, normal(join(quads.map(turned)).single()), 0f)
            }
        }
    }

    @Test
    fun `other shapes are left as they are`() {
        val slope = floatArrayOf(0f, 0f, 0f, 0f, 1f, 1f, 1f, 1f, 1f, 1f, 0f, 0f)
        val half = floatArrayOf(0f, 1f, 0f, 0f, 1f, 0.5f, 1f, 1f, 0.5f, 1f, 1f, 0f)
        val quads = join(listOf(slope, half))
        assertEquals(2, quads.size)
        assertArrayEquals(slope, quads[0])
        assertArrayEquals(half, quads[1])
    }
}
