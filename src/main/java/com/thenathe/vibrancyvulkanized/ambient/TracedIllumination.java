package com.thenathe.vibrancyvulkanized.ambient;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.thenathe.vibrancyvulkanized.GlobalIllumination;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.config.HardwareRayTracing;
import com.thenathe.vibrancyvulkanized.render.LightFrame;
import com.thenathe.vibrancyvulkanized.rt.LightSources;
import com.thenathe.vibrancyvulkanized.rt.RayTracing;
import java.util.function.LongPredicate;
import kotlin.Unit;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

/**
 * Global illumination with hardware ray tracing. The light on surfaces near the camera comes from rays through the real
 * terrain, see {@code TracedSurfaces}. Everything else, which is what is further away, plants and other shapes without
 * straight sides, and all that isn't ready yet, keeps the light of the volume. Where rays can't be used at all that is
 * everything, so that it looks like "On".
 */
public final class TracedIllumination {
    /** What the terrain shader needs. */
    record Light(GpuTextureView texture, long table) {
    }

    private static Light light;

    private TracedIllumination() {
    }

    /** Null while the light of the volume has to do. */
    static Light light() {
        return light;
    }

    /** Whether the config screen shows {@code mode} as something that this device can't do. */
    public static boolean isUnavailable(GlobalIllumination mode) {
        return mode == GlobalIllumination.RAY_TRACED && HardwareRayTracing.INSTANCE.unavailableReason() != null;
    }

    /** For the player: why it looks like "On" at the moment. Null if it doesn't. */
    public static Component notice() {
        Component unavailableReason = HardwareRayTracing.INSTANCE.unavailableReason();

        if (unavailableReason != null) {
            return Component.translatable("config.vibrancy.globalIllumination.mode.no_ray_tracing", unavailableReason);
        }

        if (RayTracing.getNeedsRestart()) {
            return Component.translatable("config.vibrancy.globalIllumination.mode.restart");
        }

        if (VibrancySettings.globalIllumination == GlobalIllumination.RAY_TRACED && RayTracing.getFailure() != null) {
            return Component.translatable("config.vibrancy.globalIllumination.mode.failed", RayTracing.getFailure());
        }

        return null;
    }

    /** Outside of render passes, after the structure for rays was brought up to date. {@code isVisible} is asked for sections. */
    static void update(LightFrame frame, LightSources sources, LongPredicate isVisible) {
        var scene = RayTracing.INSTANCE.getIlluminationScene$com_thenathe_vibrancy_vulkanized();

        if (scene == null) {
            stop();
            return;
        }

        try {
            var camera = new BlockPos(frame.camera.intX, frame.camera.intY, frame.camera.intZ);
            scene.updateSurfaces(camera, sources, isVisible::test, (tracer, isChanging) -> {
                EntityIllumination.update(frame, tracer, isChanging);
                return Unit.INSTANCE;
            });
            EntityIllumination.setTexture(scene.getEntityLight());

            GpuTextureView surfaceLight = scene.getSurfaceLight();
            light = surfaceLight == null ? null : new Light(surfaceLight, scene.getSurfaceTable());
        } catch (Throwable problem) {
            RayTracing.INSTANCE.fail(problem);
            stop();
        }
    }

    static void stop() {
        light = null;
        EntityIllumination.setTexture(null);
    }
}
