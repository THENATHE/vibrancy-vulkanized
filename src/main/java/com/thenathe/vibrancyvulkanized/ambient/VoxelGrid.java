package com.thenathe.vibrancyvulkanized.ambient;

/**
 * A section and everything next to it as one cube of blocks, so that solvers can walk through it without looking sections
 * up. Coordinates go from 0 to 47, the section in the middle starts at 16. Reused for one section after the other.
 */
final class VoxelGrid {
    static final int SIZE = 48;
    static final int CELLS = SIZE * SIZE * SIZE;
    static final int ORIGIN = 16;

    /** In {@link #closedToRays}: light changes its colour in here. */
    static final int TINTED = 0x40;

    /** How far away in the arrays the block on each side is. */
    static final int[] STEP = new int[Face.COUNT];
    /** Which of the 27 sections a cell is in, numbered y, z, x. */
    static final byte[] SECTION_OF = new byte[CELLS];
    /** Where it is in that section, see {@link VoxelSection#index}. */
    static final short[] CELL_OF = new short[CELLS];

    static {
        for (int face = 0; face < Face.COUNT; face++) {
            STEP[face] = index(Face.X[face], Face.Y[face], Face.Z[face]);
        }

        for (int y = 0; y < SIZE; y++) {
            for (int z = 0; z < SIZE; z++) {
                for (int x = 0; x < SIZE; x++) {
                    int index = index(x, y, z);
                    SECTION_OF[index] = (byte) ((y >> 4) * 9 + (z >> 4) * 3 + (x >> 4));
                    CELL_OF[index] = (short) VoxelSection.index(x & 15, y & 15, z & 15);
                }
            }
        }
    }

    final char[] kind = new char[CELLS];
    final byte[] closedToLight = new byte[CELLS];
    final byte[] closedToRays = new byte[CELLS];
    final byte[] sky = new byte[CELLS];

    private final VoxelKinds kinds;

    VoxelGrid(VoxelKinds kinds) {
        this.kinds = kinds;
    }

    static int index(int x, int y, int z) {
        return (y * SIZE + z) * SIZE + x;
    }

    /** Whether something between a block and the one on side {@code face} of it is in the way. */
    static boolean isClosed(byte[] closed, int index, int face) {
        return ((closed[index] >> face | closed[index + STEP[face]] >> (face ^ 1)) & 1) != 0;
    }

    static boolean isSolid(byte[] closed, int index) {
        return (closed[index] & VoxelKind.ALL_CLOSED) == VoxelKind.ALL_CLOSED;
    }

    /** Takes the 27 sections around the one to solve, numbered y, z, x. Missing ones count as dark air. */
    void load(VoxelSection[] sections) {
        byte[] lightMasks = kinds.closedToLight();
        byte[] rayMasks = kinds.closedToRays();

        for (int index = 0; index < CELLS; index++) {
            VoxelSection section = sections[SECTION_OF[index]];

            if (section == null) {
                kind[index] = VoxelKinds.AIR;
                closedToLight[index] = 0;
                closedToRays[index] = 0;
                sky[index] = 0;
                continue;
            }

            int cell = CELL_OF[index];
            char id = section.kindAt(cell);
            kind[index] = id;
            closedToLight[index] = lightMasks[id];
            closedToRays[index] = rayMasks[id];
            sky[index] = section.skyAt(cell);
        }
    }

    VoxelKind kindAt(int index) {
        return kinds.get(kind[index]);
    }

    int emissionAt(int index) {
        return kinds.emissionOf(kind[index]);
    }

    int dampeningAt(int index) {
        return kinds.dampeningOf(kind[index]);
    }
}
