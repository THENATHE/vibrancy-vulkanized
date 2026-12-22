package com.thenathe.vibrancyvulkanized.ambient;

/** The sides of a block, in the order of the game's directions. The opposite of a side is the same number with the last bit flipped. */
final class Face {
    static final int DOWN = 0;
    static final int UP = 1;
    static final int NORTH = 2;
    static final int SOUTH = 3;
    static final int WEST = 4;
    static final int EAST = 5;
    static final int COUNT = 6;

    /** One step towards each side. */
    static final int[] X = {0, 0, 0, 0, -1, 1};
    static final int[] Y = {-1, 1, 0, 0, 0, 0};
    static final int[] Z = {0, 0, -1, 1, 0, 0};

    private Face() {
    }
}
