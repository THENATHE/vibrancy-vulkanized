package com.thenathe.vibrancyvulkanized.render;

/** How far subtle lights reach: they are gone two blocks away, which leaves the blocks right around them. */
public final class SubtleLightFalloff {
    /** The light's own block and all that touch it. Go through them by index to get each one's offset and strength. */
    public static final int BLOCKS = 27;

    private static final float RANGE = 2.0F;

    private static final float[] STRENGTHS = new float[BLOCKS];

    static {
        for (int index = 0; index < BLOCKS; index++) {
            STRENGTHS[index] = strength(offsetX(index), offsetY(index), offsetZ(index));
        }
    }

    private SubtleLightFalloff() {
    }

    public static float strength(int x, int y, int z) {
        return Math.max(0.0F, 1 - (float) Math.sqrt(x * x + y * y + z * z) / RANGE);
    }

    public static int offsetX(int index) {
        return index % 3 - 1;
    }

    public static int offsetY(int index) {
        return index / 3 % 3 - 1;
    }

    public static int offsetZ(int index) {
        return index / 9 - 1;
    }

    /** How much of the light is left at one of the {@link #BLOCKS}. */
    public static float strengthAt(int index) {
        return STRENGTHS[index];
    }
}
