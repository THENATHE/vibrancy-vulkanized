package com.thenathe.vibrancyvulkanized.rt

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.lwjgl.system.MemoryUtil

/** What global illumination knows about blocks, and the memory layout that traced_surfaces.glsl expects. */
class SectionSurfacesTest {
    private val uvs = floatArrayOf(0.25f, 0f, 0.25f, 0.5f, 0.5f, 0.5f, 0.5f, 0f)

    /** Corners of a level square, seen from above unless [isDown]. */
    private fun level(x: Float, y: Float, z: Float, size: Float = 1f, isDown: Boolean = false): FloatArray {
        val corners = listOf(x to z, x to z + size, x + size to z + size, x + size to z)
        return (if (isDown) corners.reversed() else corners).flatMap { listOf(it.first, y, it.second) }.toFloatArray()
    }

    private fun build(vararg quads: Pair<Triple<Int, Int, Int>, FloatArray>): SectionSurfaces {
        val builder = SectionSurfaces.Builder()
        quads.forEach { (block, corners) -> builder.add(block.first, block.second, block.third, corners, uvs, 0x112233, 0) }
        return builder.build()
    }

    @Test
    fun `sides of a block are told apart by where they face`() {
        val block = Triple(3, 4, 5)
        val surfaces = build(block to level(3f, 5f, 5f), block to level(3f, 4f, 5f, isDown = true)).surfaces

        assertArrayEquals(intArrayOf(0, 1), surfaces.map { it.side }.toIntArray())
        assertTrue(surfaces.all { it.cell == (4 shl 8 or (5 shl 4) or 3) && it.depth == 0 && !it.isInside })
    }

    @Test
    fun `the top of a slab is inside of its block`() {
        val top = build(Triple(0, 0, 0) to level(0f, 0.5f, 0f)).surfaces.single()

        assertEquals(1, top.direction())
        assertTrue(top.isInside)
        assertEquals(128, top.depth)
    }

    @Test
    fun `crooked, small and distant quads are left out`() {
        val block = Triple(0, 0, 0)
        val crooked = level(0f, 1f, 0f).also { it[1] = 0f }
        assertTrue(build(block to crooked).isEmpty)
        assertTrue(build(block to level(0f, 1f, 0f, size = 0.4f)).isEmpty)
        assertTrue(build(block to level(0f, 2f, 0f)).isEmpty)
    }

    @Test
    fun `plants are kept apart from what light can fall on`() {
        val blade = floatArrayOf(0.1f, 1f, 0.1f, 0.1f, 0f, 0.1f, 0.9f, 0f, 0.9f, 0.9f, 1f, 0.9f)

        assertFalse(SectionSurfaces.canBeSurface(blade))
        assertFalse(SectionSurfaces.canBeSurface(level(0f, 0.5f, 0f, size = 0.2f)))
        assertTrue(SectionSurfaces.canBeSurface(level(0f, 0.5f, 0f)))
    }

    @Test
    fun `the largest quad stands for all on the same side`() {
        val block = Triple(0, 0, 0)
        val large = level(0f, 1f, 0f)
        val builder = SectionSurfaces.Builder()
        builder.add(0, 0, 0, level(0f, 1f, 0f, size = 0.5f), uvs, 1, 0)
        builder.add(0, 0, 0, large, uvs, 2, 0)
        builder.add(0, 0, 0, large, uvs, 3, 0)

        assertEquals(2, builder.build().surfaces.single().tint)
        assertTrue(build(block to large).looksLike(build(block to large)))
        assertFalse(build(block to large).looksLike(builder.build()))
    }

    @Test
    fun `surfaces are found by the number and sides in their block`() {
        val low = Triple(1, 0, 0)
        val high = Triple(2, 0, 0)
        val surfaces = build(high to level(2f, 1f, 0f), low to level(1f, 1f, 0f), low to level(1f, 0f, 0f, isDown = true))
        surfaces.surfaces.forEachIndexed { index, surface -> surface.page = 10 + index }
        surfaces.surfaces[2].sky = 15

        val memory = MemoryUtil.nmemAlloc(surfaces.bytes())
        surfaces.write(memory)

        assertEquals(0, MemoryUtil.memGetInt(memory))
        assertEquals(0b11, MemoryUtil.memGetInt(memory + 4))
        assertEquals(2 shl 12 or 0b10, MemoryUtil.memGetInt(memory + 8))

        val record = memory + SectionSurfaces.CELLS * 4L + 2 * SectionSurfaces.BYTES_PER_SURFACE
        assertEquals(12, MemoryUtil.memGetInt(record))
        assertEquals(16384, MemoryUtil.memGetInt(record + 4))
        assertEquals(32768 or (32768 shl 16), MemoryUtil.memGetInt(record + 8))
        assertEquals(0x112233, MemoryUtil.memGetInt(record + 12))
        assertEquals(15 shl 24, MemoryUtil.memGetInt(record + 16))
        MemoryUtil.nmemFree(memory)
    }
}
