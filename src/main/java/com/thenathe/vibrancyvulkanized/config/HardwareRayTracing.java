package com.thenathe.vibrancyvulkanized.config;

import com.mojang.blaze3d.systems.RenderSystem;
import com.thenathe.vibrancyvulkanized.rt.RayTracing;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/** What the config screen says about hardware ray tracing. */
public final class HardwareRayTracing {
    private HardwareRayTracing() {
    }

    /** Why the switch can't be used, null if ray tracing works on this device or will after a restart. */
    public static @Nullable Component unavailableReason() {
        if (!RenderSystem.getDevice().getDeviceInfo().backendName().equals("Vulkan")) {
            return Component.translatable("config.vibrancy.unavailable.needs_vulkan");
        }

        String reason = RayTracing.unavailableReason();
        return reason == null || RayTracing.getNeedsRestart() ? null : Component.translatable("config.vibrancy.unavailable.ray_tracing", reason);
    }

    /** Why it doesn't work at the moment although it can be turned on. */
    public static @Nullable Component notice() {
        String failure = RayTracing.getFailure();

        if (RayTracing.getNeedsRestart()) {
            return Component.translatable("config.vibrancy.rayTracing.enabled.restart");
        }

        return failure == null ? null : Component.translatable("config.vibrancy.rayTracing.enabled.failed", failure);
    }
}
