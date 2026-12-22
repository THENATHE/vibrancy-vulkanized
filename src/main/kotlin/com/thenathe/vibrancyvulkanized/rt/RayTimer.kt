package com.thenathe.vibrancyvulkanized.rt

import com.mojang.blaze3d.systems.RenderSystem

/** Tells a [RayPace] how long the graphics card took for rays, some frames later when that is known. */
internal class RayTimer(private val pace: RayPace) : AutoCloseable {
    private companion object {
        /** More than the frames that can be on their way at once. */
        const val SLOTS = 8
    }

    private val pool = RenderSystem.getDevice().createTimestampQueryPool(SLOTS * 2)
    private val rays = IntArray(SLOTS)
    private var slot = 0

    fun start() {
        if (rays[slot] > 0) {
            val start = pool.getValue(slot * 2)
            val end = pool.getValue(slot * 2 + 1)

            if (start.isPresent && end.isPresent) {
                pace.measured((end.asLong - start.asLong) * RenderSystem.getDevice().deviceInfo.timestampPeriod().toDouble(), rays[slot])
            }
        }

        RenderSystem.getDevice().createCommandEncoder().writeTimestamp(pool, slot * 2)
    }

    fun stop(rays: Int) {
        RenderSystem.getDevice().createCommandEncoder().writeTimestamp(pool, slot * 2 + 1)
        this.rays[slot] = rays
        slot = (slot + 1) % SLOTS
    }

    override fun close() = pool.close()
}
