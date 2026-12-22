package com.thenathe.vibrancyvulkanized.ambient

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AmbientSamplerTest {
    private fun tile(vararg cells: Pair<Triple<Int, Int, Int>, Int>) = AmbientTile.write { tile ->
        for ((cell, value) in cells) {
            val index = AmbientTile.index(cell.first + AmbientTile.MARGIN, cell.second + AmbientTile.MARGIN, cell.third + AmbientTile.MARGIN)
            tile[index] = value.toByte()
            tile[index + 3] = -1
        }
    }

    @Test
    fun `blends between blocks`() {
        val tile = tile(Triple(4, 4, 4) to 0, Triple(5, 4, 4) to 255)
        val out = FloatArray(3)
        AmbientSampler.sample(tile, 5f, 4.5f, 4.5f, out)
        assertEquals(0.5f, out[0], 0.01f)
        AmbientSampler.sample(tile, 5.5f, 4.5f, 4.5f, out)
        assertEquals(1f, out[0], 0.01f)
    }

    @Test
    fun `leaves out blocks without a value`() {
        val tile = tile(Triple(4, 4, 4) to 255)
        val out = FloatArray(3)
        assertEquals(0.5f, AmbientSampler.sample(tile, 5f, 4.5f, 4.5f, out), 0.01f)
        assertEquals(1f, out[0], 0.01f)
        assertEquals(0f, AmbientSampler.sample(tile, 9.5f, 4.5f, 4.5f, out))
    }

    @Test
    fun `brightness is added in the game's own curve`() {
        assertEquals(0.4f, AmbientSampler.addBrightness(0.4f, 0f), 1e-4f)
        assertEquals(1f, AmbientSampler.addBrightness(1f, 0.5f), 1e-4f)
        val level = AmbientSampler.addBrightness(0f, 0.25f)
        assertEquals(0.25f, level / (4 - 3 * level), 1e-4f)
    }
}
