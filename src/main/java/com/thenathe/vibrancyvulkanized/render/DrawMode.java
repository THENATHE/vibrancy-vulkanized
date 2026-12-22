package com.thenathe.vibrancyvulkanized.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.DeviceFeatures;

/** The ways to submit many terrain draws at once. Which of them exist depends on the backend and the driver. */
public enum DrawMode {
    SEPARATE,
    INTERLEAVED,
    INDIRECT,
    SINGLE;

    private static DrawMode current = findSupported();

    public static DrawMode getCurrent() {
        return current;
    }

    /** Can be set to another supported mode to try it out, lists that already exist keep theirs. */
    public static void setCurrent(DrawMode mode) {
        current = mode;
    }

    private static DrawMode findSupported() {
        for (DrawMode mode : values()) {
            if (mode.isSupported()) {
                return mode;
            }
        }

        throw new IllegalStateException("No way to draw terrain is supported");
    }

    public boolean isSupported() {
        DeviceFeatures features = RenderSystem.getDevice().getDeviceInfo().features();

        return switch (this) {
            case SEPARATE -> features.multiDrawDirectSeparate();
            case INTERLEAVED -> features.multiDrawDirectInterleaved();
            case INDIRECT -> features.multiDrawIndirect();
            case SINGLE -> true;
        };
    }
}
