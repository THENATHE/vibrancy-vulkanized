package com.thenathe.vibrancyvulkanized.rt

import org.lwjgl.system.MemoryUtil

/** The `TracedLight` struct of ray_query_term.glsl. */
internal object LightRecord {
    const val BYTES = 32

    /** The position is relative to the origin of the acceleration structure. */
    fun write(target: Long, x: Float, y: Float, z: Float, sectionTable: Long) {
        MemoryUtil.memPutFloat(target, x)
        MemoryUtil.memPutFloat(target + 4, y)
        MemoryUtil.memPutFloat(target + 8, z)
        MemoryUtil.memPutFloat(target + 12, 0f)
        MemoryUtil.memPutLong(target + 16, sectionTable)
        MemoryUtil.memPutLong(target + 24, 0)
    }
}
