package com.thenathe.vibrancyvulkanized.config

import com.mojang.blaze3d.systems.RenderSystem
import com.thenathe.vibrancyvulkanized.rt.RayTracing
import net.minecraft.network.chat.Component

/** What the config screen says about hardware ray tracing. */
object HardwareRayTracing {
    /** Why the switch can't be used, null if ray tracing works on this device or will after a restart. */
    fun unavailableReason(): Component? {
        if (RenderSystem.getDevice().deviceInfo.backendName() != "Vulkan") {
            return Component.translatable("config.vibrancy.unavailable.needs_vulkan")
        }

        val reason = RayTracing.unavailableReason()
        return if (reason == null || RayTracing.getNeedsRestart()) null else Component.translatable("config.vibrancy.unavailable.ray_tracing", reason)
    }

    /** Why it doesn't work at the moment although it can be turned on. */
    fun notice(): Component? {
        val failure = RayTracing.getFailure()

        return when {
            RayTracing.getNeedsRestart() -> Component.translatable("config.vibrancy.rayTracing.enabled.restart")
            failure != null -> Component.translatable("config.vibrancy.rayTracing.enabled.failed", failure)
            else -> null
        }
    }
}
