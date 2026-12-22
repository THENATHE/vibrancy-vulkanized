package com.thenathe.vibrancyvulkanized.surface

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * What the shaders know about a surface, four bytes per texel of the block's texture: how steeply it rises along u and v,
 * roughness, and height. Slopes are worked out here and not in the shader, where the neighbours of a texel at the edge of a
 * sprite belong to another block. In smaller mip levels they average out, so relief is gone before it could shimmer.
 */
object SurfaceTexels {
    /** Stands for no slope, and for the average height. */
    const val MIDDLE = 128

    private const val SLOPE = 3f
    /** How much smoother the bright parts of a texture are than the dark ones. */
    private const val POLISH = 0.5f
    /** Roughness of what a material texture marks as fully shiny, relative to the rest of the block. */
    private const val SHINY = 0.4f

    /**
     * [brightness] has a value from 0 to 1 per texel, or NaN for a hole. [shine] is the block's material texture in the same
     * range, null if it has none.
     */
    fun create(width: Int, height: Int, brightness: FloatArray, shine: FloatArray?, material: SurfaceMaterial): ByteArray {
        val solid = brightness.filterNot { it.isNaN() }
        val average = if (solid.isEmpty()) 0f else solid.average().toFloat()
        // dark blocks have as much relief as pale ones
        val heights = FloatArray(brightness.size) {
            if (brightness[it].isNaN()) Float.NaN else ((brightness[it] - average) / max(average, 0.1f) * 0.5f).coerceIn(-0.5f, 0.5f)
        }
        // bumps have the same size in packs with a higher resolution
        val step = max(width / 16, 1)
        val texels = ByteArray(brightness.size * 4)

        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                val own = if (heights[index].isNaN()) 0f else heights[index]

                // most blocks continue on the other side, and holes don't count as deep
                fun rise(x: Int, y: Int) = heights[Math.floorMod(y, height) * width + Math.floorMod(x, width)].let { if (it.isNaN()) own else it }

                val alongU = (rise(x + step, y) - rise(x - step, y)) * SLOPE * material.relief
                val alongV = (rise(x, y + step) - rise(x, y - step)) * SLOPE * material.relief
                val polished = material.roughness * (1 - own * POLISH)
                val roughness = polished * (1 - (shine?.get(index) ?: 0f) * (1 - SHINY))

                texels[index * 4] = signed(alongU)
                texels[index * 4 + 1] = signed(alongV)
                texels[index * 4 + 2] = (roughness.coerceIn(0f, 1f) * 255).roundToInt().toByte()
                texels[index * 4 + 3] = signed(own * 2 * material.relief)
            }
        }

        return texels
    }

    private fun signed(value: Float) = (MIDDLE + (value.coerceIn(-1f, 1f) * 127).roundToInt()).toByte()

    /** The next mip level. */
    fun halve(width: Int, height: Int, texels: ByteArray): ByteArray {
        val halfWidth = max(width / 2, 1)
        val halfHeight = max(height / 2, 1)
        val result = ByteArray(halfWidth * halfHeight * 4)

        for (y in 0 until halfHeight) {
            for (x in 0 until halfWidth) {
                val left = x * 2
                val right = minOf(left + 1, width - 1)
                val top = y * 2 * width
                val bottom = minOf(y * 2 + 1, height - 1) * width

                for (channel in 0 until 4) {
                    fun at(index: Int) = texels[index * 4 + channel].toInt() and 0xFF

                    result[(y * halfWidth + x) * 4 + channel] = ((at(top + left) + at(top + right) + at(bottom + left) + at(bottom + right) + 2) / 4).toByte()
                }
            }
        }

        return result
    }
}
