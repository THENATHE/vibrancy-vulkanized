package com.thenathe.vibrancyvulkanized.ambient

import com.mojang.logging.LogUtils
import com.thenathe.vibrancyvulkanized.rt.RayTracing
import net.minecraft.network.chat.Component

/**
 * Global illumination with hardware ray tracing, which doesn't exist yet. Choosing it gives what "On" does, and the settings
 * screen says so. docs/changes/ambient-light.md has the design and what it needs from the ray tracing code.
 */
object TracedIllumination {
    private val LOGGER = LogUtils.getLogger()
    private var hasReported = false

    /** For the player: why it looks like "On". */
    fun notice(): Component {
        // a restart would not help, so there is no point in asking for one
        val reason = RayTracing.unavailableReason().takeUnless { RayTracing.needsRestart }

        return if (reason == null) {
            Component.translatable("config.vibrancy.globalIllumination.mode.not_yet")
        } else {
            Component.translatable("config.vibrancy.globalIllumination.mode.no_ray_tracing", reason)
        }
    }

    /** Called while it is chosen. */
    fun reportFallback() {
        if (!hasReported) {
            hasReported = true
            LOGGER.info("(Vibrancy) Ray traced global illumination is not part of this version, using the normal one")
        }
    }
}
