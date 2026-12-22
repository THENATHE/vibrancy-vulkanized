package com.thenathe.vibrancyvulkanized.ambient;

/** A block light as the bounce solver sees it: where it is in its block, how far it reaches and what colour it has. */
record VoxelLight(float red, float green, float blue, float radius, float offsetX, float offsetY, float offsetZ) {
}
