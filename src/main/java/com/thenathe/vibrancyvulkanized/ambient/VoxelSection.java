package com.thenathe.vibrancyvulkanized.ambient;

import it.unimi.dsi.fastutil.chars.CharPredicate;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.Arrays;

/** The blocks and the sky light of one section. Immutable. Cells are numbered y, z, x like the game's light data. */
final class VoxelSection {
    static final int CELLS = 4096;

    /** Null if all blocks are {@link #uniformKind}. */
    private final char[] kinds;
    private final char uniformKind;
    /** Levels from 0 to 15, null if all are {@link #uniformSky}. */
    private final byte[] sky;
    private final byte uniformSky;

    VoxelSection(char[] kinds, char uniformKind, byte[] sky, byte uniformSky) {
        this.kinds = kinds;
        this.uniformKind = uniformKind;
        this.sky = sky;
        this.uniformSky = uniformSky;
    }

    /** Drops whatever turns out to be the same everywhere. */
    static VoxelSection of(char[] kinds, byte[] sky) {
        return new VoxelSection(isUniform(kinds) ? null : kinds, kinds[0], isUniform(sky) ? null : sky, sky[0]);
    }

    private static boolean isUniform(char[] values) {
        for (char value : values) {
            if (value != values[0]) {
                return false;
            }
        }

        return true;
    }

    static boolean isUniform(byte[] values) {
        for (byte value : values) {
            if (value != values[0]) {
                return false;
            }
        }

        return true;
    }

    static int index(int x, int y, int z) {
        return y << 8 | z << 4 | x;
    }

    boolean isAllAir() {
        return kinds == null && uniformKind == VoxelKinds.AIR;
    }

    char kindAt(int index) {
        return kinds == null ? uniformKind : kinds[index];
    }

    byte skyAt(int index) {
        return sky == null ? uniformSky : sky[index];
    }

    boolean hasSameBlocks(VoxelSection other) {
        return uniformKind == other.uniformKind && Arrays.equals(kinds, other.kinds);
    }

    boolean hasSameSky(VoxelSection other) {
        return uniformSky == other.uniformSky && Arrays.equals(sky, other.sky);
    }

    /** The cells that hold a kind for which {@code test} is true. */
    int[] find(CharPredicate test) {
        var found = new IntArrayList();

        if (kinds == null) {
            if (test.test(uniformKind)) {
                for (int index = 0; index < CELLS; index++) {
                    found.add(index);
                }
            }

            return found.toIntArray();
        }

        char last = kinds[0];
        boolean isWanted = test.test(last);

        for (int index = 0; index < kinds.length; index++) {
            if (kinds[index] != last) {
                last = kinds[index];
                isWanted = test.test(last);
            }

            if (isWanted) {
                found.add(index);
            }
        }

        return found.toIntArray();
    }
}
