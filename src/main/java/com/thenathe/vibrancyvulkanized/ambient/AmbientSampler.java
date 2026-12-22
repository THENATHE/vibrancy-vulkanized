package com.thenathe.vibrancyvulkanized.ambient;

/** Reads results the way {@code ambient_light.glsl} does. Coordinates are relative to the section. */
final class AmbientSampler {
    private AmbientSampler() {
    }

    /**
     * Blends between the blocks around a point, leaving out those without a value. {@code out} gets three values from 0 to 1.
     * Returns how much of the surroundings had one, and leaves {@code out} alone if that is nothing.
     */
    static float sample(byte[] tile, float x, float y, float z, float[] out) {
        float gridX = toGrid(x);
        float gridY = toGrid(y);
        float gridZ = toGrid(z);
        int baseX = Math.min((int) gridX, AmbientTile.SIZE - 2);
        int baseY = Math.min((int) gridY, AmbientTile.SIZE - 2);
        int baseZ = Math.min((int) gridZ, AmbientTile.SIZE - 2);
        float red = 0.0F;
        float green = 0.0F;
        float blue = 0.0F;
        float total = 0.0F;

        for (int corner = 0; corner < 8; corner++) {
            int offsetX = corner & 1;
            int offsetY = corner >> 1 & 1;
            int offsetZ = corner >> 2;
            int index = AmbientTile.index(baseX + offsetX, baseY + offsetY, baseZ + offsetZ);

            if (tile[index + 3] == 0) {
                continue;
            }

            float weight = weight(gridX - baseX, offsetX) * weight(gridY - baseY, offsetY) * weight(gridZ - baseZ, offsetZ);
            red += weight * value(tile, index);
            green += weight * value(tile, index + 1);
            blue += weight * value(tile, index + 2);
            total += weight;
        }

        if (total > 0.0F) {
            out[0] = red / total;
            out[1] = green / total;
            out[2] = blue / total;
        }

        return total;
    }

    /** Only blocks next to a surface have bounced light, so things in the air get that of what is below them. */
    static boolean sampleNearSurface(byte[] tile, float x, float y, float z, float[] out) {
        for (int down = 0; down <= 3; down++) {
            if (y - down >= -0.5F && sample(tile, x, y - down, z, out) > 0.05F) {
                return true;
            }
        }

        return false;
    }

    /** Block light with the falloff that the shader gives it. Levels go from 0 to 1. */
    static float shapeBlockLevel(float level) {
        float brightness = toBrightness(level);
        return toLevel(brightness * (0.6F + 1.6F * level * level * level));
    }

    /** The light level that is brighter by {@code brightness} in the game's lightmap. Levels go from 0 to 1. */
    static float addBrightness(float level, float brightness) {
        return toLevel(toBrightness(level) + brightness);
    }

    /** The game's curve from light levels to brightness. */
    private static float toBrightness(float level) {
        return level / (4 - 3 * level);
    }

    private static float toLevel(float brightness) {
        float target = Math.min(brightness, 1.0F);
        return 4 * target / (1 + 3 * target);
    }

    /** Never below 0, so that a cast to int rounds down. */
    private static float toGrid(float coordinate) {
        return Math.clamp(coordinate + AmbientTile.MARGIN - 0.5F, 0.0F, AmbientTile.SIZE - 1.0F);
    }

    private static float weight(float fraction, int offset) {
        return offset == 1 ? fraction : 1 - fraction;
    }

    private static float value(byte[] tile, int index) {
        return (tile[index] & 0xFF) / 255.0F;
    }
}
