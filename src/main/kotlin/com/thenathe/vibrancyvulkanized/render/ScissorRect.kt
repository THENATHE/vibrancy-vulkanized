package com.thenathe.vibrancyvulkanized.render

import org.joml.Matrix4fc
import org.joml.Vector4f
import kotlin.math.ceil
import kotlin.math.floor

/** The part of the screen a box can cover. */
data class ScissorRect(
    @JvmField
    val x: Int,
    @JvmField
    val y: Int,
    @JvmField
    val width: Int,
    @JvmField
    val height: Int
) {
    companion object {
        /**
         * Takes a cube around [x], [y], [z] in the space [viewProjection] transforms from. Returns the whole screen if the
         * cube reaches behind the camera, and null if it is not on screen.
         */
        fun aroundCube(viewProjection: Matrix4fc, x: Float, y: Float, z: Float, halfSize: Float, screenWidth: Int, screenHeight: Int): ScissorRect? {
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            val corner = Vector4f()

            repeat(8) {
                corner.set(
                    x + if (it and 1 == 0) -halfSize else halfSize,
                    y + if (it and 2 == 0) -halfSize else halfSize,
                    z + if (it and 4 == 0) -halfSize else halfSize,
                    1f
                )
                viewProjection.transform(corner)

                if (corner.w <= 0.01f) {
                    return ScissorRect(0, 0, screenWidth, screenHeight)
                }

                minX = minOf(minX, corner.x / corner.w)
                minY = minOf(minY, corner.y / corner.w)
                maxX = maxOf(maxX, corner.x / corner.w)
                maxY = maxOf(maxY, corner.y / corner.w)
            }

            val left = floor((minX.coerceIn(-1f, 1f) * 0.5f + 0.5f) * screenWidth).toInt()
            val bottom = floor((minY.coerceIn(-1f, 1f) * 0.5f + 0.5f) * screenHeight).toInt()
            val right = ceil((maxX.coerceIn(-1f, 1f) * 0.5f + 0.5f) * screenWidth).toInt()
            val top = ceil((maxY.coerceIn(-1f, 1f) * 0.5f + 0.5f) * screenHeight).toInt()

            return if (right <= left || top <= bottom) null else ScissorRect(left, bottom, right - left, top - bottom)
        }
    }
}
