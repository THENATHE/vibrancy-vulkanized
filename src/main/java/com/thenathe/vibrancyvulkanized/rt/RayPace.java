package com.thenathe.vibrancyvulkanized.rt;

/**
 * How many rays fit into a frame. Graphics cards differ by a factor of twenty in how fast they trace, so this goes by the
 * time that the rays of earlier frames took and gives them a part of the frame.
 */
final class RayPace {
    private static final int MIN_RAYS = 20_000;
    private static final int MAX_RAYS = 2_000_000;

    /** A guess for a slow card, until there is a result. */
    private static final float FIRST_GUESS = 12.0F;
    private static final float SMOOTHING = 0.15F;
    /** Below this many rays the time is mostly that of starting and ending. */
    private static final int WORTH_MEASURING = 15_000;

    enum Effort {
        /** For light that changes slowly by itself, which goes on for as long as the sun moves. */
        CALM(0.07F, 1.2F),
        NORMAL(0.12F, 2.0F),
        /** For what the player has just changed, which is soon done. */
        URGENT(0.25F, 4.0F);

        /** The part of the frame that rays can have. */
        private final float share;
        private final float maxMilliseconds;

        Effort(float share, float maxMilliseconds) {
            this.share = share;
            this.maxMilliseconds = maxMilliseconds;
        }
    }

    private float nanosecondsPerRay = FIRST_GUESS;

    float nanosecondsPerRay() {
        return nanosecondsPerRay;
    }

    void measured(double nanoseconds, int rays) {
        if (rays >= WORTH_MEASURING && nanoseconds > 0) {
            nanosecondsPerRay += ((float) (nanoseconds / rays) - nanosecondsPerRay) * SMOOTHING;
        }
    }

    int rays(float frameSeconds, Effort effort) {
        float milliseconds = Math.min(frameSeconds * 1000 * effort.share, effort.maxMilliseconds);
        return Math.clamp((int) (milliseconds * 1.0e6F / nanosecondsPerRay), MIN_RAYS, MAX_RAYS);
    }
}
