package com.thenathe.vibrancyvulkanized.rt;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import java.util.OptionalLong;

/** Tells a {@link RayPace} how long the graphics card took for rays, some frames later when that is known. */
final class RayTimer implements AutoCloseable {
    /** More than the frames that can be on their way at once. */
    private static final int SLOTS = 8;

    private final RayPace pace;
    private final GpuQueryPool pool = RenderSystem.getDevice().createTimestampQueryPool(SLOTS * 2);
    private final int[] rays = new int[SLOTS];
    private int slot;

    RayTimer(RayPace pace) {
        this.pace = pace;
    }

    void start() {
        if (rays[slot] > 0) {
            OptionalLong start = pool.getValue(slot * 2);
            OptionalLong end = pool.getValue(slot * 2 + 1);
            if (start.isPresent() && end.isPresent()) {
                pace.measured((end.getAsLong() - start.getAsLong()) * (double) RenderSystem.getDevice().getDeviceInfo().timestampPeriod(), rays[slot]);
            }
        }
        RenderSystem.getDevice().createCommandEncoder().writeTimestamp(pool, slot * 2);
    }

    void stop(int rays) {
        RenderSystem.getDevice().createCommandEncoder().writeTimestamp(pool, slot * 2 + 1);
        this.rays[slot] = rays;
        slot = (slot + 1) % SLOTS;
    }

    @Override
    public void close() {
        pool.close();
    }
}
