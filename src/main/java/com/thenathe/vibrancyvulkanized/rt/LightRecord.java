package com.thenathe.vibrancyvulkanized.rt;

import org.lwjgl.system.MemoryUtil;

/** The {@code TracedLight} struct of ray_query_term.glsl. */
final class LightRecord {
    static final int BYTES = 32;

    private LightRecord() {
    }

    /** The position is relative to the origin of the acceleration structure. */
    static void write(long target, float x, float y, float z, long sectionTable) {
        MemoryUtil.memPutFloat(target, x);
        MemoryUtil.memPutFloat(target + 4, y);
        MemoryUtil.memPutFloat(target + 8, z);
        MemoryUtil.memPutFloat(target + 12, 0.0F);
        MemoryUtil.memPutLong(target + 16, sectionTable);
        MemoryUtil.memPutLong(target + 24, 0);
    }
}
