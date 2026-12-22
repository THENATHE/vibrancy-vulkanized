package com.thenathe.vibrancyvulkanized.rt;

import com.thenathe.vibrancyvulkanized.ambient.VoxelSun;
import org.jspecify.annotations.Nullable;

/** What global illumination is made from, apart from the blocks. */
public record LightSources(@Nullable VoxelSun sun, float lampBrightness, float glowBrightness) {
}
