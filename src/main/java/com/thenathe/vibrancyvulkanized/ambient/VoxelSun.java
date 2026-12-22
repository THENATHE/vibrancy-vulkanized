package com.thenathe.vibrancyvulkanized.ambient;

/** Light from the sun or the moon. The direction points towards it and has length 1. */
public record VoxelSun(float x, float y, float z, float red, float green, float blue) {
    boolean isDark() {
        return Math.max(red, Math.max(green, blue)) < 0.004F;
    }
}
