package com.thenathe.vibrancyvulkanized.rt

import com.thenathe.vibrancyvulkanized.render.LightLimit

/** Which lights are worth rays, and how a light gets from its shadow map to rays and back without a visible jump. */
internal object RayBudget {
    /** How many of the nearest lights are ray traced. [distancesSquared] is sorted. */
    fun count(distancesSquared: List<Double>, limit: Int, distance: Int): Int {
        val maxSquared = distance.toDouble() * distance
        val near = distancesSquared.indexOfFirst { it > maxSquared }
        return minOf(if (near < 0) distancesSquared.size else near, limit)
    }

    /**
     * The part of a light that is drawn with rays, the rest uses its shadow map. Moves towards what is [wanted] over
     * [seconds], but never to something that isn't there yet. [current] is null for a light that just came into view.
     */
    fun share(current: Float?, wanted: Boolean, canTrace: Boolean, hasMap: Boolean, seconds: Float): Float {
        val target = if (wanted) 1f else 0f

        return when {
            !canTrace -> 0f
            !hasMap -> 1f
            current == null -> target
            else -> LightLimit.approach(current, target, seconds)
        }
    }
}
