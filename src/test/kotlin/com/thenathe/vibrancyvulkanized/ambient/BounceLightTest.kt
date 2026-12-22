package com.thenathe.vibrancyvulkanized.ambient

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.sqrt

class BounceLightTest {
    private val noon = VoxelSun(0f, 1f, 0f, 1f, 1f, 1f)
    /** Shines through openings on the low x side. */
    private val morning = VoxelSun(-sqrt(0.5f), sqrt(0.5f), 0f, 1f, 1f, 1f)

    /** Solid stone with a room cut into it, floor at 0. */
    private fun room(x: IntRange = 2..12, z: IntRange = 2..12) = TestWorld().apply {
        fill(-32..47, -32..47, -32..47, TestWorld.STONE)
        fill(x, 0..3, z, VoxelKind.AIR)
    }

    @Test
    fun `a lamp around the corner lights the wall that can see its light`() {
        val world = room()
        // a corridor that leaves the room and turns
        world.fill(13..20, 0..2, 5..6, VoxelKind.AIR)
        world.fill(19..20, 0..2, 7..16, VoxelKind.AIR)
        world.set(15, 0, 5, TestWorld.LAMP)
        world.putAll()
        world.solve(smooth = false, bounce = true)

        val near = world.bounce(20, 0, 8)
        val far = world.bounce(20, 0, 14)
        assertTrue(near > 0.01f, "$near")
        assertTrue(far < near, "$far $near")
    }

    @Test
    fun `nothing gets into a sealed room`() {
        val world = room()
        world.fill(14..24, 0..3, 2..12, VoxelKind.AIR) // behind a wall of one block
        world.set(11, 1, 7, TestWorld.LAMP)
        world.putAll()
        world.solve(smooth = true, bounce = true)

        assertTrue(world.bounce(8, 0, 7) > 0.02f)

        for (x in 14..24) {
            for (y in 0..3) {
                for (z in 2..12) {
                    assertEquals(0f, world.bounce(x, y, z), "$x $y $z")
                    assertEquals(0f, world.blockLight(x, y, z), "$x $y $z")
                }
            }
        }
    }

    @Test
    fun `light takes the colour of the surface`() {
        val world = room()
        world.fill(1..1, 0..3, 2..12, TestWorld.RED)
        world.set(4, 1, 7, TestWorld.LAMP)
        world.putAll()
        world.solve(smooth = false, bounce = true)

        fun redness(x: Int) = world.bounce(x, 0, 11, 0) / world.bounce(x, 0, 11, 1)
        assertTrue(redness(2) > 1.2f, "${redness(2)}")
        assertTrue(redness(2) > redness(11))
    }

    @Test
    fun `the sun bounces into a dark room`() {
        val world = room()
        world.fill(-32..1, 0..47, -32..47, VoxelKind.AIR)
        world.fill(1..1, 0..3, -32..47, TestWorld.STONE)
        world.fill(1..1, 0..2, 6..8, VoxelKind.AIR)
        world.setSky { x, y, z -> if (y < 0) 0 else if (x < 1) 15 else if (x == 1 && z in 6..8 && y < 3) 14 else if (x in 2..12 && y < 4 && z in 2..12) 10 else 0 }
        world.putAll()
        world.solve(smooth = false, bounce = true, sun = morning)

        // the ceiling sees the sunlit floor, which can't see itself
        val inside = world.bounce(5, 3, 7)
        assertTrue(inside > 0.01f, "$inside")
        // and passes some of it back to the rest of the floor
        val floor = world.bounce(5, 0, 7)
        assertTrue(floor > 0f && floor < inside, "$floor")

        // and stops when the doorway is closed
        world.fill(1..1, 0..2, 6..8, TestWorld.STONE)
        world.putAll()
        world.settle()
        assertEquals(0f, world.bounce(5, 3, 7))
    }

    @Test
    fun `open ground gets nothing from itself`() {
        val world = TestWorld()
        world.fill(-32..47, -32..-1, -32..47, TestWorld.STONE)
        world.setSky { _, y, _ -> if (y < 0) 0 else 15 }
        world.putAll()
        world.solve(smooth = false, bounce = true, sun = noon)
        assertEquals(0f, world.bounce(8, 0, 8))

        // but a wall gets some from the ground
        world.fill(8..8, 0..4, 0..15, TestWorld.STONE)
        world.putAll()
        world.settle()
        assertTrue(world.bounce(7, 1, 8) > 0.05f, "${world.bounce(7, 1, 8)}")
    }

    @Test
    fun `corners get less than the middle of a floor`() {
        val world = room()
        world.set(7, 3, 7, TestWorld.LAMP)
        world.putAll()
        world.solve(smooth = false, bounce = true)
        assertTrue(world.bounce(2, 3, 2) < world.bounce(6, 3, 6))
    }

    @Test
    fun `a removed lamp takes its light with it`() {
        val world = room()
        world.putAll()
        world.solve(smooth = true, bounce = true)
        assertEquals(0f, world.bounce(8, 0, 7))

        world.set(4, 1, 7, TestWorld.LAMP)
        world.put(0, 0, 0)
        world.settle()
        assertTrue(world.bounce(8, 0, 7) > 0.01f)

        world.set(4, 1, 7, VoxelKind.AIR)
        world.put(0, 0, 0)
        world.settle()
        assertEquals(0f, world.bounce(8, 0, 7))
        assertEquals(0f, world.blockLight(8, 0, 7))
    }

    @Test
    fun `sections agree where they meet`() {
        val world = room(2..24)
        world.set(13, 1, 7, TestWorld.LAMP)
        world.putAll()
        world.solve(smooth = false, bounce = true)

        for (z in 2..12) {
            assertEquals(world.bounce(15, 0, z), world.bounceFrom(1, 0, 0, 15, 0, z), "$z")
            assertEquals(world.bounce(16, 0, z), world.bounceFrom(0, 0, 0, 16, 0, z), "$z")
        }
    }

    @Test
    fun `nothing is worked out again unless it has to be`() {
        val world = room()
        world.set(4, 1, 7, TestWorld.LAMP)
        world.putAll()
        world.solve(smooth = true, bounce = true)

        world.putAll()
        world.settle()
        assertEquals(listOf<Long>(), world.results)
    }
}
