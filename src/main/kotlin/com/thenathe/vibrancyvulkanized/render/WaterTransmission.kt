package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.platform.NativeImage
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import kotlin.math.roundToInt

/**
 * Water dims light far less than stained glass does, or the bottom of every lake would be nearly black.
 *
 * What passes through a translucent surface is `mix(colour, white, alpha)` with a texel of the transmission atlas. For
 * water the atlas is made with a higher alpha than the texture has, so everything that reads it, whether shadow maps or
 * rays, gets the weaker tint without having to know what is water. The pattern stays, which draws the light on the bottom.
 */
object WaterTransmission {
    /** How much of the tint in the texture is left. */
    const val STRENGTH = 0.25f

    private val sprites = setOf("block/water_still", "block/water_flow").map(Identifier::withDefaultNamespace).toSet()

    fun isWater(sprite: Identifier) = sprite in sprites

    /** The alpha for the atlas, from 0 to 255 like [alpha]. */
    fun soften(alpha: Int) = (255 - (255 - alpha) * STRENGTH).roundToInt()

    fun soften(image: NativeImage) {
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                val color = image.getPixel(x, y)
                image.setPixel(x, y, ARGB.color(soften(ARGB.alpha(color)), color))
            }
        }
    }
}
