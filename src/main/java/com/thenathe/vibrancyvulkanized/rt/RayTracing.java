package com.thenathe.vibrancyvulkanized.rt;

import com.mojang.logging.LogUtils;
import com.thenathe.vibrancyvulkanized.GlobalIllumination;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.ambient.AmbientTerrain;
import com.thenathe.vibrancyvulkanized.render.LightFrame;
import com.thenathe.vibrancyvulkanized.render.LightShadowProvider;
import com.thenathe.vibrancyvulkanized.render.ShadowMapProvider;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.typho.vibrancy.storage.RaytracedLight;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * The switch for ray traced shadows and ray traced global illumination, which share a {@link TracedScene}. All of it has to
 * be called on the render thread. While they are turned off, not possible on this device or failed, {@link #provider} and
 * {@link #getIlluminationScene} give null, and shadow maps and the light volume do the work.
 */
public final class RayTracing {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static @Nullable TracedScene scene;
    private static @Nullable RayQueryProvider active;
    private static @Nullable String failure;
    private static boolean hasReportedUnavailable;
    private static boolean wantedShadows;
    private static boolean wantedIllumination;

    private RayTracing() {
    }

    /**
     * Why ray tracing was given up although the device supports it, or null. Turning
     * {@link VibrancySettings#hardwareRayTracing} or ray traced {@link VibrancySettings#globalIllumination} off and on again
     * gives it another try.
     */
    public static @Nullable String getFailure() {
        return failure;
    }

    /** Whether it can be used until the game is closed, no matter if it is turned on. */
    public static boolean isAvailable() {
        return RayTracingSupport.isAvailable();
    }

    /** For the player, such as "the game is running on OpenGL, not Vulkan". Null if it is available. */
    public static @Nullable String unavailableReason() {
        return RayTracingSupport.unavailableReason();
    }

    /** Whether the device can do it, but only after a restart because the game was started with it turned off. */
    public static boolean getNeedsRestart() {
        return RayTracingSupport.needsRestart();
    }

    /** Whether lights get their shadows from rays. */
    public static boolean isActive() {
        return active != null;
    }

    /** The scene if it has what global illumination needs. */
    public static @Nullable TracedScene getIlluminationScene() {
        return scene != null && scene.hasSurfaces() ? scene : null;
    }

    public static void init() {
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
            if (scene != null) {
                scene.chunkLoaded(chunk.getPos().x(), chunk.getPos().z());
            }
        });
    }

    /**
     * Follows the settings. Null when shadow maps should be used. {@code maps} can answer for a ray where they leave no
     * doubt.
     */
    public static @Nullable LightShadowProvider provider(ShadowMapProvider maps) {
        boolean wantsShadows = VibrancySettings.hardwareRayTracing;
        boolean wantsIllumination = VibrancySettings.globalIllumination == GlobalIllumination.RAY_TRACED && !AmbientTerrain.INSTANCE.isUnavailable();
        if (wantsShadows && !wantedShadows || wantsIllumination && !wantedIllumination) {
            failure = null;
            hasReportedUnavailable = false;
        }
        wantedShadows = wantsShadows;
        wantedIllumination = wantsIllumination;

        if (!wantsShadows && !wantsIllumination) {
            failure = null;
            close();
        } else if (failure == null) {
            start(maps, wantsShadows, wantsIllumination);
        }
        return active;
    }

    private static void start(ShadowMapProvider maps, boolean wantsShadows, boolean wantsIllumination) {
        boolean hasScene = scene != null && scene.hasSurfaces() == wantsIllumination;
        if (hasScene && isActive() == wantsShadows) {
            return;
        }

        String reason = unavailableReason();
        if (reason != null) {
            if (!hasReportedUnavailable) {
                LOGGER.info("(Vibrancy) Ray tracing is turned on but not available, using {}: {}", describeFallback(), reason);
                hasReportedUnavailable = true;
            }
            return;
        }

        try {
            if (!hasScene) {
                close();
                scene = new TracedScene(RayTracingSupport.device(), wantsIllumination);
                LOGGER.info("(Vibrancy) Ray tracing on {}", RayTracingSupport.describeDevice());
            }
            if (active != null) {
                active.close();
            }
            active = wantsShadows ? new RayQueryProvider(scene, maps) : null;
        } catch (Throwable problem) {
            fail(problem);
        }
    }

    private static String describeFallback() {
        List<String> fallbacks = new ArrayList<>();
        if (wantedShadows) {
            fallbacks.add("shadow maps");
        }
        if (wantedIllumination) {
            fallbacks.add("global illumination without it");
        }
        return String.join(" and ", fallbacks);
    }

    /**
     * Prepares the frame, and goes back to shadow maps if that fails. {@code lights} can be anything if only global
     * illumination is on.
     */
    public static void update(List<? extends RaytracedLight> lights, List<? extends RaytracedLight> visible, LightFrame frame) {
        try {
            if (active != null) {
                active.update(lights, visible, frame);
            } else if (scene != null) {
                scene.update(List.of(), frame);
            }
        } catch (Throwable problem) {
            fail(problem);
        }
    }

    public static void fail(Throwable problem) {
        if (problem instanceof VirtualMachineError error) {
            throw error;
        }

        failure = problem.getMessage() != null ? problem.getMessage() : problem.getClass().getSimpleName();
        LOGGER.error("(Vibrancy) Ray tracing stopped working, using {} from now on", describeFallback(), problem);

        // whatever broke can also be in the way of cleaning up, which must not take the game down
        try {
            close();
        } catch (Throwable second) {
            LOGGER.warn("(Vibrancy) Ray tracing could not be cleaned up, its memory stays in use until the game is closed", second);
        }
    }

    public static void blockChanged(BlockPos pos) {
        if (scene != null) {
            scene.blockChanged(pos);
        }
    }

    /** Called whenever something in a section looks different, which includes its light. */
    public static void sectionChanged(int x, int y, int z) {
        if (scene != null) {
            scene.lightChanged(SectionPos.asLong(x, y, z));
        }
    }

    public static boolean isSettled() {
        return scene != null && scene.isSettled();
    }

    /** Numbers for the debug screen and for tests. */
    public static String describe() {
        return scene == null ? "off" : scene.describe();
    }

    public static void close() {
        RayQueryProvider provider = active;
        TracedScene oldScene = scene;
        active = null;
        scene = null;
        if (provider != null) {
            provider.close();
        }
        if (oldScene != null) {
            oldScene.close();
        }
    }
}
