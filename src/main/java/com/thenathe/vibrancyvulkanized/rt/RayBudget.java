package com.thenathe.vibrancyvulkanized.rt;

import com.thenathe.vibrancyvulkanized.render.LightLimit;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Which lights are worth rays, and how a light gets from its shadow map to rays and back without a visible jump. */
public final class RayBudget {
    private RayBudget() {
    }

    /** How many of the nearest lights are ray traced. {@code distancesSquared} is sorted. */
    public static int count(List<Double> distancesSquared, int limit, int distance) {
        double maxSquared = (double) distance * distance;
        int near = 0;
        while (near < distancesSquared.size() && !(distancesSquared.get(near) > maxSquared)) {
            near++;
        }
        return Math.min(near, limit);
    }

    /**
     * The part of a light that is drawn with rays, the rest uses its shadow map. Moves towards what is {@code wanted} over
     * {@code seconds}, but never to something that isn't there yet. {@code current} is null for a light that just came into
     * view.
     */
    public static float share(@Nullable Float current, boolean wanted, boolean canTrace, boolean hasMap, float seconds) {
        if (!canTrace) {
            return 0.0F;
        }
        if (!hasMap) {
            return 1.0F;
        }
        float target = wanted ? 1.0F : 0.0F;
        return current == null ? target : LightLimit.INSTANCE.approach(current, target, seconds);
    }
}
