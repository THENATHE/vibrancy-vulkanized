package com.thenathe.vibrancyvulkanized.ambient;

import java.util.Arrays;

/**
 * How much light every surface in a section sends back into the world. Surfaces belong to the open block in front of them
 * and are numbered by {@link Face}, pointing from that block to the surface.
 */
final class LitSurfaces {
    static final LitSurfaces DARK = new LitSurfaces(null, new float[0]);

    /** Per block, where its six surfaces start in {@link #values}, or -1. Null if everything is dark. */
    private final short[] slots;
    private final float[] values;

    LitSurfaces(short[] slots, float[] values) {
        this.slots = slots;
        this.values = values;
    }

    boolean isDark() {
        return slots == null;
    }

    static boolean areAllDark(LitSurfaces[] sections) {
        for (LitSurfaces section : sections) {
            if (!section.isDark()) {
                return false;
            }
        }

        return true;
    }

    /** Where the red value is, for {@link #value}, or -1 if the surface is dark. */
    int find(int cell, int face) {
        if (slots == null || slots[cell] < 0) {
            return -1;
        }

        return (slots[cell] * Face.COUNT + face) * 3;
    }

    float value(int index) {
        return values[index];
    }

    boolean isSameAs(LitSurfaces other) {
        return Arrays.equals(slots, other.slots) && Arrays.equals(values, other.values);
    }
}
