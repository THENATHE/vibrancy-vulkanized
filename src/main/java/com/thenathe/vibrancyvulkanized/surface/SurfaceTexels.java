package com.thenathe.vibrancyvulkanized.surface;

/**
 * What the shaders know about a surface, four bytes per texel of the block's texture: how steeply it rises along u and v,
 * roughness, and height. Slopes are worked out here and not in the shader, where the neighbours of a texel at the edge of a
 * sprite belong to another block. In smaller mip levels they average out, so relief is gone before it could shimmer.
 */
final class SurfaceTexels {
    /** Stands for no slope, and for the average height. */
    static final int MIDDLE = 128;

    private static final float SLOPE = 3.0F;
    /** How much smoother the bright parts of a texture are than the dark ones. */
    private static final float POLISH = 0.5F;
    /** Roughness of what a material texture marks as fully shiny, relative to the rest of the block. */
    private static final float SHINY = 0.4F;

    private SurfaceTexels() {
    }

    /**
     * {@code brightness} has a value from 0 to 1 per texel, or NaN for a hole. {@code shine} is the block's material texture
     * in the same range, null if it has none.
     */
    static byte[] create(int width, int height, float[] brightness, float[] shine, SurfaceMaterial material) {
        float[] heights = heights(brightness);
        // bumps have the same size in packs with a higher resolution
        int step = Math.max(width / 16, 1);
        var texels = new byte[brightness.length * 4];

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int index = y * width + x;
                float own = Float.isNaN(heights[index]) ? 0.0F : heights[index];

                // most blocks continue on the other side
                float left = heightAt(heights, width, y, Math.floorMod(x - step, width), own);
                float right = heightAt(heights, width, y, Math.floorMod(x + step, width), own);
                float above = heightAt(heights, width, Math.floorMod(y - step, height), x, own);
                float below = heightAt(heights, width, Math.floorMod(y + step, height), x, own);

                float polished = material.roughness() * (1 - own * POLISH);
                float roughness = polished * (1 - (shine == null ? 0.0F : shine[index]) * (1 - SHINY));

                texels[index * 4] = signed((right - left) * SLOPE * material.relief());
                texels[index * 4 + 1] = signed((below - above) * SLOPE * material.relief());
                texels[index * 4 + 2] = (byte) Math.round(Math.clamp(roughness, 0.0F, 1.0F) * 255);
                texels[index * 4 + 3] = signed(own * 2 * material.relief());
            }
        }

        return texels;
    }

    /** From -0.5 to 0.5 around the average, NaN for holes. Dark blocks have as much relief as pale ones. */
    private static float[] heights(float[] brightness) {
        double sum = 0.0;
        int solid = 0;

        for (float value : brightness) {
            if (!Float.isNaN(value)) {
                sum += value;
                solid++;
            }
        }

        float average = solid == 0 ? 0.0F : (float) (sum / solid);
        var heights = new float[brightness.length];

        for (int i = 0; i < heights.length; i++) {
            heights[i] = Float.isNaN(brightness[i])
                    ? Float.NaN
                    : Math.clamp((brightness[i] - average) / Math.max(average, 0.1F) * 0.5F, -0.5F, 0.5F);
        }

        return heights;
    }

    /** Holes don't count as deep, they have the height of the texel that is looked at. */
    private static float heightAt(float[] heights, int width, int y, int x, float own) {
        float height = heights[y * width + x];
        return Float.isNaN(height) ? own : height;
    }

    private static byte signed(float value) {
        return (byte) (MIDDLE + Math.round(Math.clamp(value, -1.0F, 1.0F) * 127));
    }

    /** The next mip level. */
    static byte[] halve(int width, int height, byte[] texels) {
        int halfWidth = Math.max(width / 2, 1);
        int halfHeight = Math.max(height / 2, 1);
        var result = new byte[halfWidth * halfHeight * 4];

        for (int y = 0; y < halfHeight; y++) {
            for (int x = 0; x < halfWidth; x++) {
                int left = x * 2;
                int right = Math.min(left + 1, width - 1);
                int top = y * 2 * width;
                int bottom = Math.min(y * 2 + 1, height - 1) * width;

                for (int channel = 0; channel < 4; channel++) {
                    int sum = (texels[(top + left) * 4 + channel] & 0xFF)
                            + (texels[(top + right) * 4 + channel] & 0xFF)
                            + (texels[(bottom + left) * 4 + channel] & 0xFF)
                            + (texels[(bottom + right) * 4 + channel] & 0xFF);

                    result[(y * halfWidth + x) * 4 + channel] = (byte) ((sum + 2) / 4);
                }
            }
        }

        return result;
    }
}
