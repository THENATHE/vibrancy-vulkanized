package com.thenathe.vibrancyvulkanized.ambient;

/**
 * How the blocks of a section and {@link #MARGIN} more on every side are laid out in a flat texture: five layers to a row,
 * four bytes per block. One block around is what filtering needs, and the second one is for looking at how light changes in
 * front of a surface.
 */
final class AmbientTile {
    static final int MARGIN = 2;
    static final int SIZE = 16 + 2 * MARGIN;
    static final int LAYERS_PER_ROW = 5;
    static final int WIDTH = SIZE * LAYERS_PER_ROW;
    static final int HEIGHT = SIZE * (SIZE / LAYERS_PER_ROW);
    static final int BYTES = WIDTH * HEIGHT * 4;

    private AmbientTile() {
    }

    /** Of the first byte. Coordinates start at 0 where the margin does. Layers go along z. */
    static int index(int x, int y, int z) {
        return ((z / LAYERS_PER_ROW * SIZE + y) * WIDTH + z % LAYERS_PER_ROW * SIZE + x) * 4;
    }
}
