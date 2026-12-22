package com.thenathe.vibrancyvulkanized.render

import kotlin.math.abs
import kotlin.math.max

/**
 * The CPU side of `shadow_map.glsl`: which of a light's six views a box can appear in. All coordinates are relative to
 * the light.
 */
object CubeShadowProjection {
    const val FACES = 6
    /** Same as in the shader. */
    const val FACE_SIZE = 144
    const val MAP_WIDTH = FACES * FACE_SIZE

    /** Faces in the order the shaders use: +X, -X, +Y, -Y, +Z, -Z. */
    fun axis(face: Int) = face / 2

    fun isNegative(face: Int) = face % 2 == 1

    /**
     * A view is a pyramid where the distance along its axis is at least the distance along both others, so a box can only
     * be outside of it if that holds for none of its points. Never returns false for a visible box.
     */
    fun isInFace(face: Int, minX: Double, minY: Double, minZ: Double, maxX: Double, maxY: Double, maxZ: Double): Boolean {
        val depth: Double
        val lateralA: Double
        val lateralB: Double

        when (axis(face)) {
            0 -> {
                depth = if (isNegative(face)) -minX else maxX
                lateralA = distanceToZero(minY, maxY)
                lateralB = distanceToZero(minZ, maxZ)
            }
            1 -> {
                depth = if (isNegative(face)) -minY else maxY
                lateralA = distanceToZero(minX, maxX)
                lateralB = distanceToZero(minZ, maxZ)
            }
            else -> {
                depth = if (isNegative(face)) -minZ else maxZ
                lateralA = distanceToZero(minX, maxX)
                lateralB = distanceToZero(minY, maxY)
            }
        }

        return depth > 0 && depth >= max(lateralA, lateralB)
    }

    /** The faces that [isInFace] is true for, one bit each. */
    fun facesOf(minX: Double, minY: Double, minZ: Double, maxX: Double, maxY: Double, maxZ: Double): Int {
        var faces = 0

        for (face in 0 until FACES) {
            if (isInFace(face, minX, minY, minZ, maxX, maxY, maxZ)) {
                faces = faces or (1 shl face)
            }
        }

        return faces
    }

    fun isInRadius(radius: Double, minX: Double, minY: Double, minZ: Double, maxX: Double, maxY: Double, maxZ: Double): Boolean {
        val x = distanceToZero(minX, maxX)
        val y = distanceToZero(minY, maxY)
        val z = distanceToZero(minZ, maxZ)

        return x * x + y * y + z * z <= radius * radius
    }

    private fun distanceToZero(min: Double, max: Double) = if (min <= 0 && max >= 0) 0.0 else minOf(abs(min), abs(max))
}
