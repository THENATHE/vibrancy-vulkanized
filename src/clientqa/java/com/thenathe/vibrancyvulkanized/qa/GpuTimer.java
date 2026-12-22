package com.thenathe.vibrancyvulkanized.qa;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;

import java.util.OptionalLong;

/**
 * How long the graphics card takes for the game's main render pass, which all lights are drawn in. Steadier than frame
 * times, as it leaves out the processor and showing the picture.
 */
final class GpuTimer {
    /** More than the frames that can be on their way at once. */
    private static final int FRAMES = 16;

    private static GpuQueryPool pool;
    private static boolean running;
    private static int frame;
    private static long ticks;
    private static int measured;

    static {
        LevelRenderEvents.BEFORE_RENDER_PASS.register(context -> {
            if (running) {
                collect(frame % FRAMES);
                RenderSystem.getDevice().createCommandEncoder().writeTimestamp(pool, frame % FRAMES * 2);
            }
        });
        LevelRenderEvents.AFTER_RENDER_PASS.register(context -> {
            if (running) {
                RenderSystem.getDevice().createCommandEncoder().writeTimestamp(pool, frame % FRAMES * 2 + 1);
                frame++;
            }
        });
    }

    private GpuTimer() {
    }

    static void start() {
        if (pool == null) {
            pool = RenderSystem.getDevice().createTimestampQueryPool(FRAMES * 2);
        }

        running = true;
        frame = 0;
        ticks = 0;
        measured = 0;
    }

    /** Returns the average in milliseconds. */
    static double stop() {
        running = false;
        return measured == 0 ? Double.NaN : ticks * RenderSystem.getDevice().getDeviceInfo().timestampPeriod() / 1.0e6 / measured;
    }

    private static void collect(int slot) {
        // the first round finds what is left from the last time
        if (frame < FRAMES) {
            return;
        }

        OptionalLong start = pool.getValue(slot * 2);
        OptionalLong end = pool.getValue(slot * 2 + 1);

        if (start.isPresent() && end.isPresent()) {
            ticks += end.getAsLong() - start.getAsLong();
            measured++;
        }
    }
}
