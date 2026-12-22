package com.thenathe.vibrancyvulkanized.rt

import kotlin.math.min

/**
 * How many rays fit into a frame. Graphics cards differ by a factor of twenty in how fast they trace, so this goes by the
 * time that the rays of earlier frames took and gives them a part of the frame.
 */
internal class RayPace {
    companion object {
        private const val MIN_RAYS = 20_000
        private const val MAX_RAYS = 2_000_000

        /** A guess for a slow card, until there is a result. */
        private const val FIRST_GUESS = 12f
        private const val SMOOTHING = 0.15f
        /** Below this many rays the time is mostly that of starting and ending. */
        private const val WORTH_MEASURING = 15_000
    }

    enum class Effort(val share: Float, val maxMilliseconds: Float) {
        /** For light that changes slowly by itself, which goes on for as long as the sun moves. */
        CALM(0.07f, 1.2f),
        NORMAL(0.12f, 2f),
        /** For what the player has just changed, which is soon done. */
        URGENT(0.25f, 4f)
    }

    var nanosecondsPerRay = FIRST_GUESS
        private set

    fun measured(nanoseconds: Double, rays: Int) {
        if (rays >= WORTH_MEASURING && nanoseconds > 0) {
            nanosecondsPerRay += ((nanoseconds / rays).toFloat() - nanosecondsPerRay) * SMOOTHING
        }
    }

    fun rays(frameSeconds: Float, effort: Effort): Int {
        val milliseconds = min(frameSeconds * 1000 * effort.share, effort.maxMilliseconds)

        return (milliseconds * 1e6f / nanosecondsPerRay).toInt().coerceIn(MIN_RAYS, MAX_RAYS)
    }
}
