package com.thenathe.vibrancyvulkanized.ambient

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

class RoundLightTest {
    /** A floor with a torch on it. */
    private fun plain() = TestWorld().apply {
        fill(-32..47, -1..-1, -32..47, TestWorld.STONE)
        set(8, 0, 8, TestWorld.TORCH)
        putAll()
        solve()
    }

    @Test
    fun `light is as strong in every direction`() {
        val world = plain()

        // 5 blocks away, once along an axis and once at a slope of 3 to 4
        assertEquals(world.blockLight(13, 0, 8), world.blockLight(11, 0, 12), 0.6f)
        // the game would have 4 levels here
        assertTrue(world.blockLight(13, 0, 13) > 4.5f, "${world.blockLight(13, 0, 13)}")
    }

    @Test
    fun `a floor is as bright as the game makes it on average`() {
        val world = plain()
        var game = 0f
        var smoothed = 0f

        for (x in -8..24) {
            for (z in -8..24) {
                fun brightness(level: Float) = level / 15 / (4 - level / 5)
                game += brightness(max(0, 14 - abs(x - 8) - abs(z - 8)).toFloat())
                smoothed += brightness(AmbientSampler.shapeBlockLevel(world.blockLight(x, 0, z) / 15) * 15)
            }
        }

        assertEquals(1f, smoothed / game, 0.08f)
    }

    @Test
    fun `light falls off evenly`() {
        val world = plain()

        for (distance in 1..8) {
            val drop = world.blockLight(8 + distance, 0, 8) - world.blockLight(9 + distance, 0, 8)
            assertTrue(drop in 0.8f..1.6f, "$drop at $distance")
        }
    }

    @Test
    fun `walls stop light`() {
        val world = plain()
        world.fill(10..10, -32..47, -32..47, TestWorld.STONE)
        world.putAll()
        world.settle()

        for (x in 11..20) {
            assertEquals(0f, world.blockLight(x, 0, 8), "at $x")
        }

        assertTrue(world.blockLight(9, 0, 8) > 11f)
    }

    @Test
    fun `light goes around walls and gets darker on the way`() {
        val world = TestWorld()
        world.fill(-32..47, -1..-1, -32..47, TestWorld.STONE)
        world.fill(-32..47, 2..2, -32..47, TestWorld.STONE)
        world.fill(10..10, 0..1, -32..10, TestWorld.STONE)
        world.set(8, 0, 8, TestWorld.TORCH)
        world.putAll()
        world.solve()

        // straight through the wall it would be 4 blocks, around it more than 6
        val around = 2 * sqrt(4f + 9f)
        assertTrue(world.blockLight(12, 0, 8) in 1f..(14.2f - around * RoundLight.STEP / 100f + 1f), "${world.blockLight(12, 0, 8)}")
    }

    @Test
    fun `light doesn't slip through where two blocks only touch by an edge`() {
        val world = TestWorld()
        world.fill(-32..47, -32..47, -32..47, TestWorld.STONE)
        world.fill(4..7, 0..1, 4..7, VoxelKind.AIR)
        world.fill(8..11, 0..1, 8..11, VoxelKind.AIR)
        world.set(5, 0, 5, TestWorld.TORCH)
        world.putAll()
        world.solve()

        assertTrue(world.blockLight(7, 0, 7) > 9f)
        assertEquals(0f, world.blockLight(8, 0, 8))
    }

    @Test
    fun `slabs stop light on their closed side`() {
        val world = TestWorld()
        world.fill(-32..47, 4..4, -32..47, TestWorld.SLAB)
        world.set(8, 5, 8, TestWorld.TORCH)
        world.putAll()
        world.solve()

        assertTrue(world.blockLight(8, 4, 8) > 11f)
        assertEquals(0f, world.blockLight(8, 3, 8))
    }

    @Test
    fun `a full block that shines lights what is around it but not what is behind a wall`() {
        val world = TestWorld()
        world.set(8, 0, 8, VoxelKind(VoxelKind.ALL_CLOSED, emission = 15))
        world.set(9, 0, 8, TestWorld.STONE)
        world.set(8, 0, 9, VoxelKind(VoxelKind.ALL_CLOSED, emission = 3))
        world.putAll()
        world.solve()

        assertTrue(world.blockLight(7, 0, 8) > 12f)
        assertEquals(0f, world.blockLight(9, 0, 8))
        assertTrue(world.blockLight(10, 0, 8) in 7f..12.5f, "${world.blockLight(10, 0, 8)}")
    }

    @Test
    fun `sections agree where they meet`() {
        val world = plain()
        world.set(15, 0, 3, TestWorld.TORCH)
        world.set(17, 0, 5, TestWorld.STONE)
        world.putAll()
        world.settle()

        for (z in 0..15) {
            for (y in 0..3) {
                assertEquals(world.blockLight(15, y, z), world.blockLightFrom(1, 0, 0, 15, y, z), "15 $y $z")
                assertEquals(world.blockLight(16, y, z), world.blockLightFrom(0, 0, 0, 16, y, z), "16 $y $z")
            }
        }
    }

    @Test
    fun `sky light spreads under a roof and stays full in the open`() {
        val world = TestWorld()
        world.fill(-32..47, -1..-1, -32..47, TestWorld.STONE)
        world.fill(8..47, 3..3, -32..47, TestWorld.STONE)
        world.setSky { x, y, _ -> if (y < 0) 0 else if (x < 8 || y > 3) 15 else if (y == 3) 0 else max(0, 15 - (x - 7)) }
        world.putAll()
        world.solve()

        assertEquals(15f, world.skyLight(2, 0, 8), 0.1f)
        assertTrue(world.skyLight(9, 0, 8) in 11f..14f)
        assertTrue(world.skyLight(14, 0, 8) in 4f..9f)
        assertEquals(0f, world.skyLight(25, 0, 8), 0.1f)
    }
}
