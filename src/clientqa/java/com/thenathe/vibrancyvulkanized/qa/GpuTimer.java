package com.thenathe.vibrancyvulkanized.qa;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.resources.Identifier;

import java.util.OptionalLong;

/**
 * How long the graphics card takes for the game's main render pass, which all lights are drawn in, and for that together with
 * everything the mod does right before it. Steadier than frame times, as it leaves out the processor and showing the picture.
 */
final class GpuTimer {
    /** More than the frames that can be on their way at once. */
    private static final int FRAMES = 16;

    private static final int QUERIES = 3;
    static final Identifier BEFORE_THE_MOD = Identifier.fromNamespaceAndPath("vibrancy_vulkanized_clientqa", "before_the_mod");

    private static GpuQueryPool pool;
    private static boolean running;
    private static int frame;
    private static long ticks;
    private static long ticksWithPreparation;
    private static int measured;
    private static long recentTicks;
    private static int recentlyMeasured;

    static {
        LevelRenderEvents.BEFORE_RENDER_PASS.addPhaseOrdering(BEFORE_THE_MOD, Event.DEFAULT_PHASE);
        LevelRenderEvents.BEFORE_RENDER_PASS.register(BEFORE_THE_MOD, context -> {
            if (running) {
                collect(frame % FRAMES);
                RenderSystem.getDevice().createCommandEncoder().writeTimestamp(pool, frame % FRAMES * QUERIES + 2);
            }
        });
        LevelRenderEvents.BEFORE_RENDER_PASS.register(context -> {
            if (running) {
                RenderSystem.getDevice().createCommandEncoder().writeTimestamp(pool, frame % FRAMES * QUERIES);
            }
        });
        LevelRenderEvents.AFTER_RENDER_PASS.register(context -> {
            if (running) {
                RenderSystem.getDevice().createCommandEncoder().writeTimestamp(pool, frame % FRAMES * QUERIES + 1);
                frame++;
            }
        });
    }

    private GpuTimer() {
    }

    static void start() {
        if (pool == null) {
            pool = RenderSystem.getDevice().createTimestampQueryPool(FRAMES * QUERIES);
        }

        running = true;
        frame = 0;
        ticks = 0;
        ticksWithPreparation = 0;
        measured = 0;
        recentTicks = 0;
        recentlyMeasured = 0;
    }

    /** The main pass and what the mod does before it, on average since this was last called. */
    static double recent() {
        double average = average(recentTicks, recentlyMeasured);
        recentTicks = 0;
        recentlyMeasured = 0;
        return average;
    }

    /** Returns the average of the main pass in milliseconds. */
    static double stop() {
        running = false;
        return average(ticks, measured);
    }

    /** The same with what the mod does before it. After {@link #stop}. */
    static double withPreparation() {
        return average(ticksWithPreparation, measured);
    }

    private static double average(long ticks, int frames) {
        return frames == 0 ? Double.NaN : ticks * RenderSystem.getDevice().getDeviceInfo().timestampPeriod() / 1.0e6 / frames;
    }

    private static void collect(int slot) {
        // the first round finds what is left from the last time
        if (frame < FRAMES) {
            return;
        }

        OptionalLong start = pool.getValue(slot * QUERIES);
        OptionalLong end = pool.getValue(slot * QUERIES + 1);
        OptionalLong early = pool.getValue(slot * QUERIES + 2);

        if (start.isPresent() && end.isPresent() && early.isPresent()) {
            ticks += end.getAsLong() - start.getAsLong();
            ticksWithPreparation += end.getAsLong() - early.getAsLong();
            measured++;
            recentTicks += end.getAsLong() - early.getAsLong();
            recentlyMeasured++;
        }
    }
}
