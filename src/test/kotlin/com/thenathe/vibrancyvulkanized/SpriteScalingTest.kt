package com.thenathe.vibrancyvulkanized

import com.mojang.blaze3d.platform.NativeImage
import com.thenathe.vibrancyvulkanized.render.SpriteScaling
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SpriteScalingTest {
    /** Two frames below each other, every pixel with a colour of its own. */
    private fun frames(width: Int, height: Int) = NativeImage(width, height * 2, false).also {
        for (y in 0 until it.height) {
            for (x in 0 until width) {
                it.setPixel(x, y, color(x, y))
            }
        }
    }

    private fun color(x: Int, y: Int) = -0x1000000 or (x shl 8) or y

    @Test
    fun `an overlay for a larger texture covers all of it`() {
        frames(16, 16).use { image ->
            SpriteScaling.scale(image, 16, 16, 64, 64).use { scaled ->
                assertEquals(64, scaled.width)
                assertEquals(128, scaled.height)
                assertEquals(color(0, 0), scaled.getPixel(3, 3))
                assertEquals(color(15, 15), scaled.getPixel(63, 63))
                assertEquals(color(0, 16), scaled.getPixel(0, 64))
                assertEquals(color(15, 31), scaled.getPixel(63, 127))
            }
        }
    }

    @Test
    fun `frames stay apart at sizes that don't divide`() {
        frames(16, 16).use { image ->
            SpriteScaling.scale(image, 16, 16, 24, 24).use { scaled ->
                assertEquals(48, scaled.height)
                assertEquals(color(15, 15), scaled.getPixel(23, 23))
                assertEquals(color(0, 16), scaled.getPixel(0, 24))
            }
        }

        frames(32, 32).use { image ->
            SpriteScaling.scale(image, 32, 32, 16, 16).use { scaled ->
                assertEquals(32, scaled.height)
                assertEquals(color(30, 30), scaled.getPixel(15, 15))
                assertEquals(color(0, 32), scaled.getPixel(0, 16))
            }
        }
    }
}
