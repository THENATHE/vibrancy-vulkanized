package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.systems.RenderSystem

/** The ways to submit many terrain draws at once. Which of them exist depends on the backend and the driver. */
enum class DrawMode {
    SEPARATE,
    INTERLEAVED,
    INDIRECT,
    SINGLE;

    val isSupported: Boolean
        get() {
            val features = RenderSystem.getDevice().deviceInfo.features()

            return when (this) {
                SEPARATE -> features.multiDrawDirectSeparate()
                INTERLEAVED -> features.multiDrawDirectInterleaved()
                INDIRECT -> features.multiDrawIndirect()
                SINGLE -> true
            }
        }

    companion object {
        /** Can be set to another supported mode to try it out, lists that already exist keep theirs. */
        @JvmStatic
        var current: DrawMode = entries.first { it.isSupported }
    }
}
