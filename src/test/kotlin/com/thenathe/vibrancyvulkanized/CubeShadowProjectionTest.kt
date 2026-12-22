package com.thenathe.vibrancyvulkanized

import com.thenathe.vibrancyvulkanized.render.CubeShadowProjection
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.random.Random

class CubeShadowProjectionTest {
    /** The same choice as directionToFace in shadow_map.glsl. */
    private fun faceOf(x: Double, y: Double, z: Double): Int = when {
        abs(x) >= abs(y) && abs(x) >= abs(z) -> if (x > 0) 0 else 1
        abs(y) >= abs(z) -> if (y > 0) 2 else 3
        else -> if (z > 0) 4 else 5
    }

    @Test
    fun `no face misses a box that has a point in it`() {
        val random = Random(1)

        repeat(5000) {
            val min = DoubleArray(3) { random.nextDouble(-20.0, 20.0) }
            val max = DoubleArray(3) { min[it] + random.nextDouble(0.1, 18.0) }

            repeat(20) {
                val point = DoubleArray(3) { random.nextDouble(min[it], max[it]) }
                assertTrue(CubeShadowProjection.isInFace(faceOf(point[0], point[1], point[2]), min[0], min[1], min[2], max[0], max[1], max[2]))
            }
        }
    }

    @Test
    fun `a section off to one side is in few faces`() {
        val faces = (0 until CubeShadowProjection.FACES).filter { CubeShadowProjection.isInFace(it, 8.0, -4.0, -4.0, 16.0, 4.0, 4.0) }
        assertEquals(listOf(0), faces)
    }

    @Test
    fun `the faces of a box are those it is in`() {
        val random = Random(2)

        repeat(1000) {
            val min = DoubleArray(3) { random.nextDouble(-20.0, 20.0) }
            val max = DoubleArray(3) { min[it] + random.nextDouble(0.1, 18.0) }
            val faces = CubeShadowProjection.facesOf(min[0], min[1], min[2], max[0], max[1], max[2])

            repeat(CubeShadowProjection.FACES) { face ->
                assertEquals(CubeShadowProjection.isInFace(face, min[0], min[1], min[2], max[0], max[1], max[2]), faces and (1 shl face) != 0)
            }

            // a box without any would be left out of the shadow map
            assertTrue(faces != 0)
        }
    }

    @Test
    fun `radius is measured to the closest point`() {
        assertTrue(CubeShadowProjection.isInRadius(5.0, 4.0, -1.0, -1.0, 20.0, 1.0, 1.0))
        assertFalse(CubeShadowProjection.isInRadius(5.0, 4.0, 4.0, 4.0, 20.0, 20.0, 20.0))
        assertTrue(CubeShadowProjection.isInRadius(0.1, -1.0, -1.0, -1.0, 1.0, 1.0, 1.0))
    }

    @Test
    fun `sizes match the shader`() {
        val shader = Files.readString(Path.of("src/main/resources/assets/vibrancy/shaders/include/shadow_map.glsl"))
        assertTrue(shader.contains("SHADOW_FACE_SIZE = ${CubeShadowProjection.FACE_SIZE}.0;"))
    }
}
