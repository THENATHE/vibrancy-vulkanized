package com.thenathe.vibrancyvulkanized.ambient

import kotlin.math.floor

/** Reads results the way `ambient_light.glsl` does. Coordinates are relative to the section. */
object AmbientSampler {
    /**
     * Blends between the blocks around a point, leaving out those without a value. [out] gets three values from 0 to 1.
     * Returns how much of the surroundings had one, and leaves [out] alone if that is nothing.
     */
    fun sample(tile: ByteArray, x: Float, y: Float, z: Float, out: FloatArray): Float {
        val gridX = (x + AmbientTile.MARGIN - 0.5f).coerceIn(0f, AmbientTile.SIZE - 1f)
        val gridY = (y + AmbientTile.MARGIN - 0.5f).coerceIn(0f, AmbientTile.SIZE - 1f)
        val gridZ = (z + AmbientTile.MARGIN - 0.5f).coerceIn(0f, AmbientTile.SIZE - 1f)
        val baseX = floor(gridX).toInt().coerceAtMost(AmbientTile.SIZE - 2)
        val baseY = floor(gridY).toInt().coerceAtMost(AmbientTile.SIZE - 2)
        val baseZ = floor(gridZ).toInt().coerceAtMost(AmbientTile.SIZE - 2)
        var red = 0f
        var green = 0f
        var blue = 0f
        var total = 0f

        for (corner in 0 until 8) {
            val offsetX = corner and 1
            val offsetY = corner shr 1 and 1
            val offsetZ = corner shr 2
            val index = AmbientTile.index(baseX + offsetX, baseY + offsetY, baseZ + offsetZ)

            if (tile[index + 3].toInt() == 0) {
                continue
            }

            val weight = weight(gridX - baseX, offsetX) * weight(gridY - baseY, offsetY) * weight(gridZ - baseZ, offsetZ)
            red += weight * value(tile, index)
            green += weight * value(tile, index + 1)
            blue += weight * value(tile, index + 2)
            total += weight
        }

        if (total > 0f) {
            out[0] = red / total
            out[1] = green / total
            out[2] = blue / total
        }

        return total
    }

    /** Only blocks next to a surface have bounced light, so things in the air get that of what is below them. */
    fun sampleNearSurface(tile: ByteArray, x: Float, y: Float, z: Float, out: FloatArray): Boolean {
        for (down in 0..3) {
            if (y - down >= -0.5f && sample(tile, x, y - down, z, out) > 0.05f) {
                return true
            }
        }

        return false
    }

    /** Block light with the falloff that the shader gives it. Levels go from 0 to 1. */
    fun shapeBlockLevel(level: Float): Float {
        val brightness = level / (4 - 3 * level)
        val target = (brightness * (0.6f + 1.6f * level * level * level)).coerceAtMost(1f)
        return 4 * target / (1 + 3 * target)
    }

    /** The light level that is brighter by [brightness] in the game's lightmap. Levels go from 0 to 1. */
    fun addBrightness(level: Float, brightness: Float): Float {
        val target = (level / (4 - 3 * level) + brightness).coerceAtMost(1f)
        return 4 * target / (1 + 3 * target)
    }

    private fun weight(fraction: Float, offset: Int) = if (offset == 1) fraction else 1 - fraction

    private fun value(tile: ByteArray, index: Int) = (tile[index].toInt() and 0xFF) / 255f
}
