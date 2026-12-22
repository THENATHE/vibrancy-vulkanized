package com.thenathe.vibrancyvulkanized.ambient;

/** A light at a place relative to the section that is being solved. */
record PlacedLight(VoxelLight kind, float x, float y, float z) {
    boolean reachesSection() {
        float dx = x - Math.clamp(x, 0.0F, 16.0F);
        float dy = y - Math.clamp(y, 0.0F, 16.0F);
        float dz = z - Math.clamp(z, 0.0F, 16.0F);
        return dx * dx + dy * dy + dz * dz < kind.radius() * kind.radius();
    }
}
