package com.thenathe.vibrancyvulkanized.render;

/** Fades out the furthest lights when there are more than may be drawn, instead of switching them off one by one. */
public final class LightLimit {
    /** The part of the limit that is fading. */
    private static final float FADING = 0.1F;
    /** How long a light takes to get from dark to its full brightness, in seconds. */
    private static final float DURATION = 0.5F;

    private LightLimit() {
    }

    /** {@code rank} is how many lights are closer, {@code count} how many there are in total. */
    public static float target(int rank, int count, int limit) {
        return count <= limit ? 1.0F : Math.clamp((limit - rank) / (limit * FADING + 1), 0.0F, 1.0F);
    }

    /** Where the fade is {@code seconds} later, so that it doesn't jump when the number of lights does. */
    public static float approach(float current, float target, float seconds) {
        float step = seconds / DURATION;
        return target > current ? Math.min(target, current + step) : Math.max(target, current - step);
    }
}
