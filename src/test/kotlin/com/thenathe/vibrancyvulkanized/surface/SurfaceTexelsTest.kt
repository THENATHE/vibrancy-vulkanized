package com.thenathe.vibrancyvulkanized.surface

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SurfaceTexelsTest {
    private val material = SurfaceMaterial(0.5f, 1f)

    private fun create(brightness: FloatArray, shine: FloatArray? = null, material: SurfaceMaterial = this.material) =
        SurfaceTexels.create(16, 16, brightness, shine, material)

    private fun ByteArray.at(x: Int, y: Int, channel: Int, width: Int = 16) = this[(y * width + x) * 4 + channel].toInt() and 0xFF

    /** A dark column on a bright block. */
    private val groove = FloatArray(256) { if (it % 16 == 8) 0.3f else 0.6f }

    @Test
    fun `an even texture is flat`() {
        val texels = create(FloatArray(256) { 0.7f })

        for (index in 0 until 256) {
            assertEquals(listOf(128, 128, 128, 128), (0 until 4).map { texels[index * 4 + it].toInt() and 0xFF })
        }
    }

    @Test
    fun `dark parts are hollows with slopes on both sides`() {
        val texels = create(groove)
        assertTrue(texels.at(8, 5, 3) < 128)
        assertTrue(texels.at(7, 5, 0) < 128, "falls towards the groove")
        assertTrue(texels.at(9, 5, 0) > 128, "rises behind it")
        assertEquals(128, texels.at(8, 5, 1), "nothing changes along it")
    }

    @Test
    fun `relief can be turned around or off`() {
        val inverted = create(groove, material = SurfaceMaterial(0.5f, -1f))
        assertTrue(inverted.at(8, 5, 3) > 128)
        assertTrue(inverted.at(7, 5, 0) > 128)
        val flat = create(groove, material = SurfaceMaterial(0.5f, 0f))
        assertEquals(128, flat.at(7, 5, 0))
        assertEquals(128, flat.at(8, 5, 3))
    }

    @Test
    fun `slopes at the edge look at the other side of the sprite`() {
        val texels = create(FloatArray(256) { if (it % 16 == 0) 0.3f else 0.6f })
        assertTrue(texels.at(15, 5, 0) < 128)
        assertTrue(texels.at(1, 5, 0) > 128)
    }

    @Test
    fun `holes have no edge`() {
        val texels = create(FloatArray(256) { if (it % 16 < 8) Float.NaN else 0.6f })
        assertEquals(128, texels.at(8, 5, 0))
        assertEquals(128, texels.at(3, 5, 0))
        create(FloatArray(256) { Float.NaN })
    }

    @Test
    fun `a material texture makes its bright parts smoother`() {
        val texels = create(FloatArray(256) { 0.5f }, FloatArray(256) { if (it < 128) 1f else 0f })
        assertTrue(texels.at(3, 2, 2) < texels.at(3, 12, 2))
        assertEquals(128, texels.at(3, 12, 2))
    }

    @Test
    fun `bumps are as steep in a finer texture`() {
        val fine = SurfaceTexels.create(64, 64, FloatArray(64 * 64) { groove[it / 64 / 4 * 16 + it % 64 / 4] }, null, material)
        assertEquals(create(groove).at(7, 5, 0), fine.at(30, 20, 0, 64))
    }

    @Test
    fun `relief is gone in small mip levels`() {
        var texels = create(groove)
        var size = 16

        while (size > 1) {
            texels = SurfaceTexels.halve(size, size, texels)
            size /= 2
        }

        assertEquals(4, texels.size)
        assertEquals(128f, texels.at(0, 0, 0, 1).toFloat(), 2f)
        assertEquals(128f, texels.at(0, 0, 3, 1).toFloat(), 2f)
    }
}
