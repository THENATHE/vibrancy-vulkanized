package com.thenathe.vibrancyvulkanized.render;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.Set;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;

/**
 * Water dims light far less than stained glass does, or the bottom of every lake would be nearly black.
 *
 * <p>What passes through a translucent surface is {@code mix(colour, white, alpha)} with a texel of the transmission atlas.
 * For water the atlas is made with a higher alpha than the texture has, so everything that reads it, whether shadow maps or
 * rays, gets the weaker tint without having to know what is water. The pattern stays, which draws the light on the bottom.
 */
public final class WaterTransmission {
    /** How much of the tint in the texture is left. */
    public static final float STRENGTH = 0.25F;

    private static final Set<Identifier> SPRITES = Set.of(
            Identifier.withDefaultNamespace("block/water_still"),
            Identifier.withDefaultNamespace("block/water_flow"));

    private WaterTransmission() {
    }

    public static boolean isWater(Identifier sprite) {
        return SPRITES.contains(sprite);
    }

    /** The alpha for the atlas, from 0 to 255 like {@code alpha}. */
    public static int soften(int alpha) {
        return Math.round(255 - (255 - alpha) * STRENGTH);
    }

    public static void soften(NativeImage image) {
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int color = image.getPixel(x, y);
                image.setPixel(x, y, ARGB.color(soften(ARGB.alpha(color)), color));
            }
        }
    }
}
