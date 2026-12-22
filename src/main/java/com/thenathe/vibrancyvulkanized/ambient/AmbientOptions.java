package com.thenathe.vibrancyvulkanized.ambient;

/** What the solver has to know besides the blocks. {@code sun} is null while it doesn't shine. */
record AmbientOptions(boolean smooth, boolean bounce, float lightBrightness, float glowBrightness, VoxelSun sun) {
}
