package com.thenathe.vibrancyvulkanized.config;

import com.mojang.renderpearl.api.device.DeviceInfo;

/** Tells slow devices from others by what they report about their abilities. Names of devices are never looked at. */
public final class DeviceTier {
    private static final int COMMON_TEXTURE_SIZE = 16384;

    private DeviceTier() {
    }

    public static boolean isLowEnd(DeviceInfo device) {
        var features = device.features();

        if (!features.drawIndirect() || !features.multiDrawIndirect() || !features.persistentMapping() || device.limits().maxTextureSize() < COMMON_TEXTURE_SIZE) {
            return true;
        }

        // only Vulkan drivers report a type, on OpenGL the game guesses it from the name of the device
        return device.backendName().equals("Vulkan") && switch (device.type()) {
            case INTEGRATED, VIRTUAL, CPU -> true;
            case DISCRETE, OTHER -> false;
        };
    }
}
