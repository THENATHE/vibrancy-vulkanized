package com.thenathe.vibrancyvulkanized

import com.thenathe.vibrancyvulkanized.render.ScissorRect
import org.joml.Matrix4f
import org.joml.Vector4f
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class ScissorRectTest {
    // looks along -Z
    private val viewProjection = Matrix4f().perspective(1.2f, 16f / 9, 0.05f, 500f)

    private fun around(x: Float, y: Float, z: Float, size: Float) = ScissorRect.aroundCube(viewProjection, x, y, z, size, 1600, 900)

    @Test
    fun `covers every point of the cube on screen`() {
        val random = Random(2)

        repeat(2000) {
            val x = random.nextFloat() * 60 - 30
            val y = random.nextFloat() * 60 - 30
            val z = -random.nextFloat() * 60
            val size = 1 + random.nextFloat() * 15
            val rect = around(x, y, z, size)

            repeat(20) {
                val point = Vector4f(
                    x + (random.nextFloat() * 2 - 1) * size,
                    y + (random.nextFloat() * 2 - 1) * size,
                    z + (random.nextFloat() * 2 - 1) * size,
                    1f
                ).mul(viewProjection)

                if (point.w > 0.05f) {
                    val pixelX = (point.x / point.w * 0.5f + 0.5f) * 1600
                    val pixelY = (point.y / point.w * 0.5f + 0.5f) * 900

                    if (pixelX > 0 && pixelX < 1600 && pixelY > 0 && pixelY < 900) {
                        assertTrue(rect != null && pixelX >= rect.x - 0.01f && pixelX <= rect.x + rect.width + 0.01f && pixelY >= rect.y - 0.01f && pixelY <= rect.y + rect.height + 0.01f)
                    }
                }
            }
        }
    }

    @Test
    fun `is the whole screen when the camera is inside`() {
        assertEquals(ScissorRect(0, 0, 1600, 900), around(0f, 0f, -2f, 16f))
    }

    @Test
    fun `is nothing off to the side`() {
        assertNull(around(200f, 0f, -50f, 5f))
    }

    @Test
    fun `stays on screen`() {
        val rect = around(20f, 0f, -30f, 10f)!!
        assertTrue(rect.x >= 0 && rect.y >= 0 && rect.x + rect.width <= 1600 && rect.y + rect.height <= 900)
    }
}
