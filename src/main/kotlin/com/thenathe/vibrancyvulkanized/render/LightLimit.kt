package com.thenathe.vibrancyvulkanized.render

/** Fades out the furthest lights when there are more than may be drawn, instead of switching them off one by one. */
object LightLimit {
    /** The part of the limit that is fading. */
    private const val FADING = 0.1f
    /** How long a light takes to get from dark to its full brightness, in seconds. */
    private const val DURATION = 0.5f

    /** [rank] is how many lights are closer, [count] how many there are in total. */
    fun target(rank: Int, count: Int, limit: Int): Float =
        if (count <= limit) 1f else ((limit - rank) / (limit * FADING + 1)).coerceIn(0f, 1f)

    /** Where the fade is [seconds] later, so that it doesn't jump when the number of lights does. */
    fun approach(current: Float, target: Float, seconds: Float): Float {
        val step = seconds / DURATION
        return if (target > current) minOf(target, current + step) else maxOf(target, current - step)
    }
}
