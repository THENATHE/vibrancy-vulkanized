package com.thenathe.vibrancyvulkanized.ambient;

import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Light that reaches a place after bouncing off a surface, found by following rays through the blocks around one section.
 *
 * <p>First {@link #light} works out how brightly the mod's lights shine on each surface, with a ray towards each light.
 * {@link #bounce} adds what surfaces get from each other, which a sunlit floor needs to light the rest of the floor. Then
 * {@link #gather} looks around from every block that has a surface and averages what it sees. A lit wall is seen from around
 * a corner, but never through another wall, and a corner sees less of everything than the middle of a wall does.
 *
 * <p>All of it is worked out from scratch for each section and doesn't depend on earlier results, on the camera or on chance.
 * Two sections agree about the blocks they share.
 */
final class BounceLight {
    /** The section and one block around it. */
    static final int SIZE = 18;
    static final int CELLS = SIZE * SIZE * SIZE;

    /** Blocks, short enough to stay inside of the grid from everywhere {@link #gather} starts. */
    static final int RAY_LENGTH = 13;
    private static final int RAYS = 96;
    /** Blocks next to each other follow different rays, which {@link #blend} averages to a picture as good as from several times as many. */
    private static final int RAY_SETS = 8;
    /** For the first bounce only every so many rays are followed. The second one averages over its errors. */
    private static final int COARSE_STEP = 3;
    /** How far the shadows of the sun are followed. */
    private static final int SUN_DISTANCE = 64;
    /** Brightness of the surface of a block that only glows, for its colour at full strength. */
    private static final float GLOW = 0.5F;

    /** Two more on each side than in the result, one for each time that it is blurred. */
    private static final int GATHER_SIZE = SIZE + 4;
    private static final int GATHER_CELLS = GATHER_SIZE * GATHER_SIZE * GATHER_SIZE;
    /** Where that starts in the grid. */
    private static final int FIRST = VoxelGrid.ORIGIN - 3;

    /** Each set is evenly spread over all directions, and so are all of them together. */
    private static final Path[][] PATHS = raySets(RAYS);
    private static final Path[][] COARSE_PATHS = raySets(RAYS / COARSE_STEP);

    /** Looks up blocks outside of the grid, for the shadows of the sun. */
    @FunctionalInterface
    interface FarBlocks {
        /** Closed sides of the block, in coordinates relative to the section in the middle. */
        int closedToRays(int x, int y, int z);
    }

    /** The blocks that a ray from the middle of a block passes, as steps through a {@link VoxelGrid}. */
    private record Path(float x, float y, float z, byte[] faces) {
        static Path towards(float x, float y, float z, float length) {
            var faces = new ByteArrayList();
            var ray = new Ray();
            ray.start(0.5F, 0.5F, 0.5F, x, y, z, length);

            for (int face = ray.next(); face >= 0; face = ray.next()) {
                faces.add((byte) face);
            }

            return new Path(x, y, z, faces.toByteArray());
        }
    }

    /** Goes from block to block along a line. Can be used again for the next one. */
    private static final class Ray {
        private int faceX;
        private int faceY;
        private int faceZ;
        /** Lengths between two sides of blocks along each axis. */
        private float stepX;
        private float stepY;
        private float stepZ;
        /** How far along the ray the next side is. */
        private float nextX;
        private float nextY;
        private float nextZ;
        private float length;

        /** The direction has length 1. */
        void start(float x, float y, float z, float dx, float dy, float dz, float length) {
            faceX = dx > 0 ? Face.EAST : Face.WEST;
            faceY = dy > 0 ? Face.UP : Face.DOWN;
            faceZ = dz > 0 ? Face.SOUTH : Face.NORTH;
            stepX = step(dx);
            stepY = step(dy);
            stepZ = step(dz);
            nextX = firstSide(x, dx, stepX);
            nextY = firstSide(y, dy, stepY);
            nextZ = firstSide(z, dz, stepZ);
            this.length = length;
        }

        private static float step(float direction) {
            return direction == 0 ? Float.POSITIVE_INFINITY : Math.abs(1 / direction);
        }

        private static float firstSide(float start, float direction, float step) {
            if (direction == 0) {
                return step;
            }

            float below = (float) Math.floor(start);
            return (direction > 0 ? below + 1 - start : start - below) * step;
        }

        /** The side that the ray leaves the block it is in through, or -1 if it ends in there. */
        int next() {
            boolean goesOn = Math.min(nextX, Math.min(nextY, nextZ)) < length;

            if (!goesOn) {
                return -1;
            }

            if (nextX <= nextY && nextX <= nextZ) {
                nextX += stepX;
                return faceX;
            }

            if (nextY <= nextZ) {
                nextY += stepY;
                return faceY;
            }

            nextZ += stepZ;
            return faceZ;
        }
    }

    private final VoxelGrid grid;
    private final Ray ray = new Ray();

    // what is being put together for the next result
    private final short[] slots = new short[VoxelSection.CELLS];
    private float[] values = new float[4096];
    private int used;

    private final float[] tint = new float[3];
    private Path sunPath;
    private float glowStrength = GLOW;
    private final float[] received = new float[3];

    private final float[] gathered = new float[GATHER_CELLS * 3];
    private final float[] blurred = new float[GATHER_CELLS * 3];
    private final boolean[] isGathered = new boolean[GATHER_CELLS];

    BounceLight(VoxelGrid grid) {
        this.grid = grid;
    }

    private static Path[][] raySets(int count) {
        Path[][] sets = new Path[RAY_SETS][count];

        for (int set = 0; set < RAY_SETS; set++) {
            float offset = (set + 0.5F) / RAY_SETS;
            float turn = set * 0.9F;

            for (int i = 0; i < count; i++) {
                float y = 1 - 2 * (i + offset) / count;
                float radius = (float) Math.sqrt(1 - y * y);
                float angle = (float) (i * Math.PI * (3 - Math.sqrt(5.0))) + turn;
                sets[set][i] = Path.towards((float) Math.cos(angle) * radius, y, (float) Math.sin(angle) * radius, RAY_LENGTH);
            }
        }

        return sets;
    }

    /** Which set a block uses. Depends on the place in the world, as sections have an even size. */
    private static int raySet(int x, int y, int z) {
        return x & 1 | (y & 1) << 1 | (z & 1) << 2;
    }

    /** {@code lights} are in blocks relative to the section in the middle, and only have to include those that reach it. */
    LitSurfaces light(List<PlacedLight> lights, VoxelSun sun, float glowBrightness, FarBlocks far) {
        glowStrength = GLOW * glowBrightness;
        Arrays.fill(slots, (short) -1);
        used = 0;

        var near = new ArrayList<PlacedLight>();

        for (PlacedLight light : lights) {
            if (light.reachesSection()) {
                near.add(light);
            }
        }

        VoxelSun sunlight = sun == null || sun.isDark() ? null : sun;

        if (sunlight != null && (sunPath == null || sunPath.x != sunlight.x() || sunPath.y != sunlight.y() || sunPath.z != sunlight.z())) {
            sunPath = Path.towards(sunlight.x(), sunlight.y(), sunlight.z(), SUN_DISTANCE);
        }

        for (int cell = 0; cell < VoxelSection.CELLS; cell++) {
            int x = cell & 15;
            int y = cell >> 8;
            int z = cell >> 4 & 15;
            int index = VoxelGrid.index(VoxelGrid.ORIGIN + x, VoxelGrid.ORIGIN + y, VoxelGrid.ORIGIN + z);

            if (!VoxelGrid.isSolid(grid.closedToRays, index)) {
                int surfaces = surfacesAt(index);

                if (surfaces != 0) {
                    lightSurfaces(cell, index, x, y, z, surfaces, near, sunlight, far);
                }
            }
        }

        return result();
    }

    private LitSurfaces result() {
        return used == 0 ? LitSurfaces.DARK : new LitSurfaces(slots.clone(), Arrays.copyOf(values, used * Face.COUNT * 3));
    }

    /**
     * The surfaces in the middle of {@code direct}, which are those of the 27 sections, with the light they get from all of
     * them.
     */
    LitSurfaces bounce(LitSurfaces[] direct) {
        LitSurfaces own = direct[13];

        if (LitSurfaces.areAllDark(direct)) {
            return own;
        }

        Arrays.fill(slots, (short) -1);
        used = 0;

        for (int cell = 0; cell < VoxelSection.CELLS; cell++) {
            int x = cell & 15;
            int y = cell >> 8;
            int z = cell >> 4 & 15;
            int index = VoxelGrid.index(VoxelGrid.ORIGIN + x, VoxelGrid.ORIGIN + y, VoxelGrid.ORIGIN + z);

            if (VoxelGrid.isSolid(grid.closedToRays, index)) {
                continue;
            }

            int nearby = surfacesAt(index);

            if (nearby == 0) {
                continue;
            }

            lookAround(index, nearby, direct, COARSE_PATHS[raySet(x, y, z)], received, 0);
            boolean isLit = received[0] + received[1] + received[2] > 0.0F;

            for (int face = 0; face < Face.COUNT; face++) {
                if ((nearby >> face & 1) == 0) {
                    continue;
                }

                int value = own.find(cell, face);

                if (value >= 0) {
                    addValue(cell, face, own.value(value), own.value(value + 1), own.value(value + 2));
                }

                if (isLit) {
                    add(cell, index, face, received[0], received[1], received[2]);
                }
            }
        }

        return result();
    }

    private int surfacesAt(int index) {
        int surfaces = 0;

        for (int face = 0; face < Face.COUNT; face++) {
            if (VoxelGrid.isClosed(grid.closedToRays, index, face)) {
                surfaces |= 1 << face;
            }
        }

        return surfaces;
    }

    /** The block whose side {@code face} of the block at {@code index} belongs to. */
    private VoxelKind surfaceKind(int index, int face) {
        boolean isOwn = (grid.closedToRays[index] >> face & 1) != 0;
        return grid.kindAt(isOwn ? index : index + VoxelGrid.STEP[face]);
    }

    private void lightSurfaces(int cell, int index, int x, int y, int z, int surfaces, List<PlacedLight> lights, VoxelSun sun, FarBlocks far) {
        for (PlacedLight light : lights) {
            addLamp(cell, index, x, y, z, surfaces, light);
        }

        if (sun != null && grid.sky[index] > 0) {
            addSun(cell, index, x, y, z, surfaces, sun, far);
        }

        for (int face = 0; face < Face.COUNT; face++) {
            if ((surfaces >> face & 1) != 0) {
                int glow = surfaceKind(index, face).glow();

                if (glow != 0) {
                    addValue(cell, face, red(glow) * glowStrength, green(glow) * glowStrength, blue(glow) * glowStrength);
                }
            }
        }
    }

    private void addLamp(int cell, int index, int x, int y, int z, int surfaces, PlacedLight light) {
        VoxelLight kind = light.kind();
        float dx = light.x() - (x + 0.5F);
        float dy = light.y() - (y + 0.5F);
        float dz = light.z() - (z + 0.5F);
        float radius = kind.radius();

        if (dx * dx + dy * dy + dz * dz >= (radius + 1) * (radius + 1)) {
            return;
        }

        boolean isVisible = false;

        for (int face = 0; face < Face.COUNT; face++) {
            if ((surfaces >> face & 1) == 0) {
                continue;
            }

            // from the middle of the surface, which is where its own light is worked out
            float toLightX = dx - Face.X[face] * 0.5F;
            float toLightY = dy - Face.Y[face] * 0.5F;
            float toLightZ = dz - Face.Z[face] * 0.5F;
            float distance = (float) Math.sqrt(toLightX * toLightX + toLightY * toLightY + toLightZ * toLightZ);
            float towards = -(toLightX * Face.X[face] + toLightY * Face.Y[face] + toLightZ * Face.Z[face]);

            if (towards <= 0 || distance >= radius) {
                continue;
            }

            if (!isVisible) {
                if (!sees(index, x, y, z, light)) {
                    return;
                }

                isVisible = true;
            }

            // same as in block_light_surface.glsl, for a surface without highlights
            float strength = (1 - distance / radius) * towards / distance * 0.5F;
            add(cell, index, face, kind.red() * tint[0] * strength, kind.green() * tint[1] * strength, kind.blue() * tint[2] * strength);
        }
    }

    private void addSun(int cell, int index, int x, int y, int z, int surfaces, VoxelSun sun, FarBlocks far) {
        boolean isVisible = false;

        for (int face = 0; face < Face.COUNT; face++) {
            float towards = -(sun.x() * Face.X[face] + sun.y() * Face.Y[face] + sun.z() * Face.Z[face]);

            if ((surfaces >> face & 1) == 0 || towards <= 0) {
                continue;
            }

            if (!isVisible) {
                if (!seesSun(index, x, y, z, far)) {
                    return;
                }

                isVisible = true;
            }

            float strength = towards * grid.sky[index] / 15.0F;
            add(cell, index, face, sun.red() * tint[0] * strength, sun.green() * tint[1] * strength, sun.blue() * tint[2] * strength);
        }
    }

    /** Adds the part of the light on a surface that it sends back. */
    private void add(int cell, int index, int face, float red, float green, float blue) {
        int albedo = surfaceKind(index, face).albedo();
        addValue(cell, face, red * red(albedo), green * green(albedo), blue * blue(albedo));
    }

    private void addValue(int cell, int face, float red, float green, float blue) {
        if (slots[cell] < 0) {
            int start = used * Face.COUNT * 3;
            int end = start + Face.COUNT * 3;

            if (end > values.length) {
                values = Arrays.copyOf(values, values.length * 2);
            }

            Arrays.fill(values, start, end, 0.0F);
            slots[cell] = (short) used++;
        }

        int value = (slots[cell] * Face.COUNT + face) * 3;
        values[value] += red;
        values[value + 1] += green;
        values[value + 2] += blue;
    }

    /** Leaves the colour of the glass in between in {@link #tint}. */
    private boolean sees(int start, int x, int y, int z, PlacedLight light) {
        Arrays.fill(tint, 1.0F);

        float dx = light.x() - (x + 0.5F);
        float dy = light.y() - (y + 0.5F);
        float dz = light.z() - (z + 0.5F);
        float distance = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        int lamp = VoxelGrid.index(
                VoxelGrid.ORIGIN + (int) Math.floor(light.x()),
                VoxelGrid.ORIGIN + (int) Math.floor(light.y()),
                VoxelGrid.ORIGIN + (int) Math.floor(light.z())
        );

        if (start == lamp || distance == 0.0F) {
            return true;
        }

        int index = start;
        ray.start(x + 0.5F, y + 0.5F, z + 0.5F, dx / distance, dy / distance, dz / distance, distance);

        for (int face = ray.next(); face >= 0; face = ray.next()) {
            int next = index + VoxelGrid.STEP[face];

            if (next == lamp) {
                // a lamp doesn't stand in its own light, but a wall between can
                return (grid.closedToRays[index] >> face & 1) == 0;
            }

            if (VoxelGrid.isClosed(grid.closedToRays, index, face)) {
                return false;
            }

            index = next;
            addTint(index);
        }

        return true;
    }

    private boolean seesSun(int start, int x, int y, int z, FarBlocks far) {
        Arrays.fill(tint, 1.0F);

        int index = start;
        boolean isInside = true;
        int blockX = x;
        int blockY = y;
        int blockZ = z;
        int closed = grid.closedToRays[start];

        for (byte face : sunPath.faces) {
            blockX += Face.X[face];
            blockY += Face.Y[face];
            blockZ += Face.Z[face];
            isInside = isInside && isInGrid(blockX) && isInGrid(blockY) && isInGrid(blockZ);

            int next;

            if (isInside) {
                index += VoxelGrid.STEP[face];
                next = grid.closedToRays[index];
            } else {
                next = far.closedToRays(blockX, blockY, blockZ);
            }

            if (((closed >> face | next >> (face ^ 1)) & 1) != 0) {
                return false;
            }

            if (isInside) {
                addTint(index);
            }

            closed = next;
        }

        return true;
    }

    private static boolean isInGrid(int coordinate) {
        return coordinate >= -VoxelGrid.ORIGIN && coordinate < VoxelGrid.SIZE - VoxelGrid.ORIGIN;
    }

    private void addTint(int index) {
        if ((grid.closedToRays[index] & VoxelGrid.TINTED) != 0) {
            int color = grid.kindAt(index).tint();
            tint[0] *= red(color);
            tint[1] *= green(color);
            tint[2] *= blue(color);
        }
    }

    /**
     * Fills {@code out} with three values per block of the section and the ones around it, and {@code isLit} with whether a
     * block has any, which only those next to a surface have. A value is how bright a white surface would look.
     * {@code surfaces} are those of the 27 sections in the grid. Returns false if all of it is dark.
     */
    boolean gather(LitSurfaces[] surfaces, float[] out, boolean[] isLit) {
        Arrays.fill(out, 0.0F);
        Arrays.fill(isLit, false);

        if (LitSurfaces.areAllDark(surfaces)) {
            return false;
        }

        Arrays.fill(isGathered, false);
        int cell = 0;

        for (int y = 0; y < GATHER_SIZE; y++) {
            for (int z = 0; z < GATHER_SIZE; z++) {
                for (int x = 0; x < GATHER_SIZE; x++) {
                    int index = VoxelGrid.index(FIRST + x, FIRST + y, FIRST + z);

                    if (!VoxelGrid.isSolid(grid.closedToRays, index)) {
                        int nearby = surfacesAt(index);
                        boolean isAir = grid.kind[index] == VoxelKinds.AIR;

                        // things that don't fill their block are lit from everywhere
                        if (nearby != 0 || !isAir) {
                            lookAround(index, isAir ? nearby : 0, surfaces, PATHS[raySet(x, y, z)], gathered, cell);
                            isGathered[cell] = true;
                        }
                    }

                    cell++;
                }
            }
        }

        return blend(out, isLit);
    }

    private void lookAround(int start, int nearby, LitSurfaces[] surfaces, Path[] paths, float[] out, int cell) {
        float red = 0.0F;
        float green = 0.0F;
        float blue = 0.0F;
        float total = 0.0F;

        for (Path path : paths) {
            float weight = weight(path, nearby);

            if (weight <= 0.0F) {
                continue;
            }

            total += weight;

            int index = start;
            float tintRed = weight;
            float tintGreen = weight;
            float tintBlue = weight;

            for (byte face : path.faces) {
                if (VoxelGrid.isClosed(grid.closedToRays, index, face)) {
                    LitSurfaces section = surfaces[VoxelGrid.SECTION_OF[index]];
                    int value = section.find(VoxelGrid.CELL_OF[index], face);

                    if (value >= 0) {
                        red += section.value(value) * tintRed;
                        green += section.value(value + 1) * tintGreen;
                        blue += section.value(value + 2) * tintBlue;
                    }

                    break;
                }

                index += VoxelGrid.STEP[face];

                if ((grid.closedToRays[index] & VoxelGrid.TINTED) != 0) {
                    int color = grid.kindAt(index).tint();
                    tintRed *= red(color);
                    tintGreen *= green(color);
                    tintBlue *= blue(color);
                }
            }
        }

        out[cell * 3] = red / total;
        out[cell * 3 + 1] = green / total;
        out[cell * 3 + 2] = blue / total;
    }

    /** Surfaces see what is in front of them, straight ahead the most. In a corner that is worked out for all of them together. */
    private static float weight(Path path, int nearby) {
        if (nearby == 0) {
            return 1.0F;
        }

        float weight = 0.0F;

        for (int face = 0; face < Face.COUNT; face++) {
            if ((nearby >> face & 1) != 0) {
                weight += Math.max(0.0F, -(path.x * Face.X[face] + path.y * Face.Y[face] + path.z * Face.Z[face]));
            }
        }

        return weight;
    }

    /** Hides the pattern of single rays. */
    private boolean blend(float[] out, boolean[] isLit) {
        blur(gathered, blurred, 1);
        blur(blurred, gathered, 2);

        boolean isAnyLit = false;
        int target = 0;

        for (int y = 2; y < GATHER_SIZE - 2; y++) {
            for (int z = 2; z < GATHER_SIZE - 2; z++) {
                for (int x = 2; x < GATHER_SIZE - 2; x++) {
                    int cell = gatherIndex(x, y, z);

                    if (isGathered[cell]) {
                        isLit[target] = true;

                        for (int channel = 0; channel < 3; channel++) {
                            float value = gathered[cell * 3 + channel];
                            out[target * 3 + channel] = value;
                            isAnyLit |= value > 0.0F;
                        }
                    }

                    target++;
                }
            }
        }

        return isAnyLit;
    }

    /** Only goes between blocks that are open to each other. */
    private void blur(float[] from, float[] to, int margin) {
        for (int y = margin; y < GATHER_SIZE - margin; y++) {
            for (int z = margin; z < GATHER_SIZE - margin; z++) {
                for (int x = margin; x < GATHER_SIZE - margin; x++) {
                    int cell = gatherIndex(x, y, z);

                    if (!isGathered[cell]) {
                        continue;
                    }

                    int index = VoxelGrid.index(FIRST + x, FIRST + y, FIRST + z);
                    float red = from[cell * 3];
                    float green = from[cell * 3 + 1];
                    float blue = from[cell * 3 + 2];
                    int weight = 1;

                    for (int face = 0; face < Face.COUNT; face++) {
                        int next = cell + gatherIndex(Face.X[face], Face.Y[face], Face.Z[face]);

                        if (isGathered[next] && !VoxelGrid.isClosed(grid.closedToRays, index, face)) {
                            red += from[next * 3];
                            green += from[next * 3 + 1];
                            blue += from[next * 3 + 2];
                            weight++;
                        }
                    }

                    to[cell * 3] = red / weight;
                    to[cell * 3 + 1] = green / weight;
                    to[cell * 3 + 2] = blue / weight;
                }
            }
        }
    }

    private static int gatherIndex(int x, int y, int z) {
        return (y * GATHER_SIZE + z) * GATHER_SIZE + x;
    }

    private static float red(int color) {
        return (color >> 16 & 0xFF) / 255.0F;
    }

    private static float green(int color) {
        return (color >> 8 & 0xFF) / 255.0F;
    }

    private static float blue(int color) {
        return (color & 0xFF) / 255.0F;
    }
}
