package com.thenathe.vibrancyvulkanized

import com.thenathe.vibrancyvulkanized.render.SmoothedLight
import net.caffeinemc.mods.sodium.client.model.light.data.LightDataAccess
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class SmoothedLightTest {
    private val wall = LightDataAccess.packFO(true)

    private fun light(level: Int, sky: Int = 0) = LightDataAccess.packBL(level) or LightDataAccess.packSL(sky)

    private fun smoothed(originX: Int = 0, levels: SmoothedLight.Levels) = SmoothedLight(levels).also { it.reset(originX, 0, 0) }

    @Test
    fun `even light stays as it is`() {
        val light = smoothed { _, _, _ -> light(15, 7) }

        assertEquals(15 * 16, SmoothedLight.blockLight(light.at(8, 8, 8)))
        assertEquals(7 * 16, SmoothedLight.skyLight(light.at(8, 8, 8)))
        assertEquals(light.at(8, 8, 8), light.sample(8, 8, 8, 8f, 8.3f, 9f))
    }

    @Test
    fun `a slope stays a slope and a peak gets rounder`() {
        val slope = smoothed { x, _, _ -> light(x.coerceIn(0, 15)) }
        assertEquals(8 * 16, SmoothedLight.blockLight(slope.at(8, 8, 8)))

        val peak = smoothed { x, y, z -> light(14 - abs(x - 8) - abs(y - 8) - abs(z - 8).coerceAtMost(4)) }
        assertTrue(SmoothedLight.blockLight(peak.at(8, 8, 8)) in 12 * 16 until 14 * 16)
    }

    @Test
    fun `light doesn't get through walls or closed corners`() {
        val behindWall = smoothed { x, _, _ -> if (x == 8) wall else light(if (x < 8) 0 else 15) }
        assertEquals(0, SmoothedLight.blockLight(behindWall.at(7, 8, 8)))

        val closedCorner = smoothed { x, _, z ->
            when {
                x == 8 && z == 7 || x == 7 && z == 8 -> wall
                x >= 8 && z >= 8 -> light(15)
                else -> light(0)
            }
        }
        assertEquals(0, SmoothedLight.blockLight(closedCorner.at(7, 8, 7)))
        assertEquals(0, SmoothedLight.blockLight(closedCorner.sample(7, 8, 7, 8f, 8.5f, 8f)))
    }

    @Test
    fun `solid blocks don't darken the open ones next to them`() {
        val light = smoothed { _, y, _ -> if (y < 8) wall else light(12) }
        assertEquals(12 * 16, SmoothedLight.blockLight(light.at(4, 8, 4)))
        assertEquals(12 * 16, SmoothedLight.blockLight(light.sample(4, 8, 4, 4f, 8.5f, 5f)))
    }

    @Test
    fun `both sections at a border agree`() {
        val levels = SmoothedLight.Levels { x, y, z -> light(Math.floorMod(x * 7 + y * 3 + z * 5, 16)) }
        val left = smoothed(0, levels)
        val right = smoothed(16, levels)

        assertEquals(left.sample(15, 5, 5, 16f, 5.5f, 6f), right.sample(16, 5, 5, 16f, 5.5f, 6f))
    }

    @Test
    fun `nothing is left over from the section before`() {
        var level = 4
        val light = SmoothedLight { _, _, _ -> light(level) }
        light.reset(0, 0, 0)
        assertEquals(4 * 16, light.at(3, 3, 3))
        level = 9
        light.reset(0, 0, 0)
        assertEquals(9 * 16, light.at(3, 3, 3))
    }
}
