package com.thenathe.vibrancyvulkanized.ambient;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The game's light levels, spread again with round falloffs.
 *
 * <p>The game counts steps from block to block, never diagonally, so its light ends in a diamond. Here light also goes
 * diagonally, by the length of the way, which makes circles. Around walls it still has to go the long way, and nothing
 * gets through where the game's light doesn't. Steps cost a bit more than the game's one level. That makes the pool of light
 * around a lamp as large as the game's: narrower along the axes, wider between them.
 */
final class RoundLight {
    static final int SIZE = AmbientTile.SIZE;
    static final int CELLS = SIZE * SIZE * SIZE;

    /** Where the result starts in the grid. */
    static final int FIRST = VoxelGrid.ORIGIN - AmbientTile.MARGIN;

    /** Levels are counted in hundredths. */
    static final int UNITS = 100;

    /**
     * What a step along an axis costs. At one level the lit part of a floor would be a third larger than the game's, with
     * this it is as large, and as bright on average.
     */
    static final int STEP = 115;

    private static final int MAX_LEVEL = 15 * UNITS;
    private static final int BUCKET = 64;
    /** Everything the result can depend on is within this many blocks of the section, at 15 levels and {@link #STEP} each. */
    private static final int REACH = 15;
    private static final int REACH_START = VoxelGrid.ORIGIN - REACH;
    private static final int REACH_END = VoxelGrid.ORIGIN + 16 + REACH;

    /** All 26 ways to leave a block. */
    private static final Move[] MOVES = findMoves();

    /** @param ways the sides to go through one after the other, in every order that leads there */
    private record Move(int offset, int cost, int[][] ways) {
    }

    private final VoxelGrid grid;
    private final int[] levels = new int[VoxelGrid.CELLS];
    private final IntArrayList[] buckets = new IntArrayList[MAX_LEVEL / BUCKET + 1];

    RoundLight(VoxelGrid grid) {
        this.grid = grid;
        Arrays.setAll(buckets, bucket -> new IntArrayList());
    }

    private static Move[] findMoves() {
        var moves = new ArrayList<Move>();

        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    var faces = new IntArrayList();

                    if (dy != 0) {
                        faces.add(dy < 0 ? Face.DOWN : Face.UP);
                    }

                    if (dz != 0) {
                        faces.add(dz < 0 ? Face.NORTH : Face.SOUTH);
                    }

                    if (dx != 0) {
                        faces.add(dx < 0 ? Face.WEST : Face.EAST);
                    }

                    if (!faces.isEmpty()) {
                        double length = Math.sqrt(faces.size());
                        moves.add(new Move(VoxelGrid.index(dx, dy, dz), (int) (STEP * length), orders(faces.toIntArray())));
                    }
                }
            }
        }

        return moves.toArray(Move[]::new);
    }

    private static int[][] orders(int[] faces) {
        List<int[]> orders = new ArrayList<>();
        addOrders(faces, 0, orders);
        return orders.toArray(int[][]::new);
    }

    /** Adds every order of {@code faces} that starts with the first {@code fixed} ones. */
    private static void addOrders(int[] faces, int fixed, List<int[]> orders) {
        if (fixed == faces.length) {
            orders.add(faces);
            return;
        }

        for (int i = fixed; i < faces.length; i++) {
            int[] order = faces.clone();
            order[fixed] = faces[i];
            order[i] = faces[fixed];
            addOrders(order, fixed + 1, orders);
        }
    }

    /**
     * Fills {@code out} with the block light from 0 to 255 of the section and the blocks around it. Solid blocks get 0, they
     * have no light of their own.
     */
    void solveBlockLight(byte[] out) {
        Arrays.fill(levels, 0);

        for (int y = REACH_START; y < REACH_END; y++) {
            for (int z = REACH_START; z < REACH_END; z++) {
                int index = VoxelGrid.index(REACH_START, y, z);

                for (int x = REACH_START; x < REACH_END; x++) {
                    int emission = grid.emissionAt(index);

                    if (emission > 0) {
                        start(index, emission * UNITS);
                    }

                    index++;
                }
            }
        }

        spread();
        write(out);
    }

    /** The same for sky light, which starts wherever the game has it at full strength. */
    void solveSkyLight(byte[] out) {
        Arrays.fill(levels, 0);

        for (int y = REACH_START; y < REACH_END; y++) {
            for (int z = REACH_START; z < REACH_END; z++) {
                int index = VoxelGrid.index(REACH_START, y, z);

                for (int x = REACH_START; x < REACH_END; x++) {
                    if (grid.sky[index] >= 15) {
                        if (isEdgeOfSky(index)) {
                            start(index, MAX_LEVEL);
                        } else {
                            levels[index] = MAX_LEVEL;
                        }
                    }

                    index++;
                }
            }
        }

        spread();
        write(out);
    }

    private boolean isEdgeOfSky(int index) {
        for (int face = 0; face < Face.COUNT; face++) {
            if (grid.sky[index + VoxelGrid.STEP[face]] < 15 && !VoxelGrid.isClosed(grid.closedToLight, index, face)) {
                return true;
            }
        }

        return false;
    }

    private void start(int index, int level) {
        levels[index] = level;
        buckets[level / BUCKET].add(index);
    }

    /** From bright to dark. No step costs less than a bucket is wide, so a bucket is never added to while it is emptied. */
    private void spread() {
        byte[] closed = grid.closedToLight;

        for (int bucket = buckets.length - 1; bucket >= 0; bucket--) {
            IntArrayList cells = buckets[bucket];

            for (int i = 0; i < cells.size(); i++) {
                int index = cells.getInt(i);
                int level = levels[index];

                if (level / BUCKET != bucket) {
                    continue; // has become brighter since
                }

                // light only gets into a solid block by starting there, and leaves it on every side
                boolean isLamp = VoxelGrid.isSolid(closed, index);

                for (Move move : MOVES) {
                    int target = index + move.offset;

                    if (VoxelGrid.isSolid(closed, target)) {
                        continue;
                    }

                    int reached = level - move.cost - grid.dampeningAt(target) * UNITS;

                    if (reached > levels[target] && isUseful(target, reached) && isAnyOpen(closed, index, move.ways, isLamp)) {
                        levels[target] = reached;
                        buckets[reached / BUCKET].add(target);
                    }
                }
            }

            cells.clear();
        }
    }

    private static boolean isAnyOpen(byte[] closed, int from, int[][] ways, boolean isLamp) {
        for (int[] way : ways) {
            if (isOpen(closed, from, way, isLamp)) {
                return true;
            }
        }

        return false;
    }

    private static boolean isOpen(byte[] closed, int from, int[] way, boolean isLamp) {
        int index = from;

        for (int i = 0; i < way.length; i++) {
            int face = way[i];

            if (i == 0 && isLamp) {
                if ((closed[index + VoxelGrid.STEP[face]] >> (face ^ 1) & 1) != 0) {
                    return false;
                }
            } else if (VoxelGrid.isClosed(closed, index, face)) {
                return false;
            }

            index += VoxelGrid.STEP[face];
        }

        return true;
    }

    /** Whether light can still get from here to where the result is read. */
    private static boolean isUseful(int index, int level) {
        int x = index % VoxelGrid.SIZE;
        int z = index / VoxelGrid.SIZE % VoxelGrid.SIZE;
        int y = index / (VoxelGrid.SIZE * VoxelGrid.SIZE);
        int distance = Math.max(outside(x), Math.max(outside(y), outside(z)));
        return distance <= REACH && level > distance * STEP;
    }

    /** How far a coordinate is from the blocks that {@link #write} reads. */
    private static int outside(int coordinate) {
        return Math.max(Math.max(FIRST - 1 - coordinate, coordinate - (FIRST + SIZE)), 0);
    }

    /** Each block is blended with the ones it is open to. That rounds off the tips of lights and the seams between them. */
    private void write(byte[] out) {
        byte[] closed = grid.closedToLight;
        int target = 0;

        for (int y = 0; y < SIZE; y++) {
            for (int z = 0; z < SIZE; z++) {
                int index = VoxelGrid.index(FIRST, FIRST + y, FIRST + z);

                for (int x = 0; x < SIZE; x++) {
                    if (VoxelGrid.isSolid(closed, index)) {
                        out[target] = 0;
                    } else {
                        int sum = levels[index] * 2;
                        int weight = 2;

                        for (int face = 0; face < Face.COUNT; face++) {
                            if (!VoxelGrid.isClosed(closed, index, face)) {
                                sum += levels[index + VoxelGrid.STEP[face]];
                                weight++;
                            }
                        }

                        out[target] = (byte) (sum * 255 / (weight * MAX_LEVEL));
                    }

                    index++;
                    target++;
                }
            }
        }
    }
}
