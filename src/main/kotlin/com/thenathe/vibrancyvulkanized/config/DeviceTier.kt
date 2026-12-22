package com.thenathe.vibrancyvulkanized.config

import com.mojang.renderpearl.api.device.DeviceInfo
import com.mojang.renderpearl.api.device.DeviceType

/** Tells slow devices from others by what they report about their abilities. Names of devices are never looked at. */
object DeviceTier {
    private const val COMMON_TEXTURE_SIZE = 16384

    fun isLowEnd(device: DeviceInfo): Boolean {
        val features = device.features()

        if (!features.drawIndirect() || !features.multiDrawIndirect() || !features.persistentMapping() || device.limits().maxTextureSize() < COMMON_TEXTURE_SIZE) {
            return true
        }

        // only Vulkan drivers report a type, on OpenGL the game guesses it from the name of the device
        return device.backendName() == "Vulkan" && when (device.type()) {
            DeviceType.INTEGRATED, DeviceType.VIRTUAL, DeviceType.CPU -> true
            DeviceType.DISCRETE, DeviceType.OTHER -> false
        }
    }
}
