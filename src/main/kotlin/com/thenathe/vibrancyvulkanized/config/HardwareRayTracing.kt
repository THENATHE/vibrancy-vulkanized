package com.thenathe.vibrancyvulkanized.config

import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.network.chat.Component

/** Whether the switch for hardware ray tracing can be used. */
object HardwareRayTracing {
    /** Shown in the config screen, null if ray tracing works on this device. */
    fun unavailableReason(): Component? {
        if (RenderSystem.getDevice().deviceInfo.backendName() != "Vulkan") {
            return Component.translatable("config.vibrancy.unavailable.needs_vulkan")
        }

        return Component.translatable("config.vibrancy.unavailable.later_version")
    }
}
