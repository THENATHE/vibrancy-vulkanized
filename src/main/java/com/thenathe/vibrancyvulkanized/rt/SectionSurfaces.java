package com.thenathe.vibrancyvulkanized.rt;

import java.util.ArrayList;
import java.util.List;
import org.lwjgl.system.MemoryUtil;

/**
 * The surfaces of one chunk section that keep the light bouncing off them, and the lamps in it. A surface is one side of a
 * block, or a side that lies inside of it like the top of a slab. Only surfaces along the axes are here, which leaves out
 * plants, torches and the like.
 *
 * <p>The shader looks a surface up by its block and side: a table has one entry per block, with a bit for each side that is
 * there and the number of the first of them.
 */
final class SectionSurfaces {
    static final int CELLS = 4096;
    /** Six on the outside of the block and six inside of it. */
    static final int SIDES = 12;
    static final int INSIDE = 6;
    static final int BYTES_PER_SURFACE = 20;
    /** Of a surface that has no room in the textures. */
    static final int NO_PAGE = -1;

    /** A surface this close to the end of its block counts as being there. The shaders have the same number. */
    private static final float OUTSIDE_DEPTH = 1.0F / 64.0F;
    /** Smaller ones, in parts of a block's side, aren't worth it. */
    private static final float MIN_AREA = 0.24F;

    /** A lamp relative to the section. */
    record Lamp(float x, float y, float z, float radius, float red, float green, float blue) {
    }

    /** What is known about a surface apart from its place. */
    static final class Surface {
        /** Number of the block, y * 256 + z * 16 + x. */
        final int cell;
        final int side;
        /** Distance from the end of the block, in 1/255 block. */
        final int depth;
        final int uvMin;
        final int uvMax;
        final int tint;
        final int glow;
        int sky;
        int page = NO_PAGE;

        private final float area;

        Surface(int cell, int side, int depth, int uvMin, int uvMax, int tint, int glow, float area) {
            this.cell = cell;
            this.side = side;
            this.depth = depth;
            this.uvMin = uvMin;
            this.uvMax = uvMax;
            this.tint = tint;
            this.glow = glow;
            this.area = area;
        }

        int direction() {
            return side % INSIDE;
        }

        /** The block in front of it, whose light it gets. */
        boolean isInside() {
            return side >= INSIDE;
        }

        int key() {
            return cell * SIDES + side;
        }

        boolean looksLike(Surface other) {
            return key() == other.key() && depth == other.depth && uvMin == other.uvMin && uvMax == other.uvMax
                    && tint == other.tint && glow == other.glow;
        }
    }

    static final SectionSurfaces EMPTY = new SectionSurfaces(new Surface[0], List.of());

    /** Sorted by block and side. */
    final Surface[] surfaces;
    final List<Lamp> lamps;
    /** Whether the sky reaches any of them. */
    boolean hasSky;

    private SectionSurfaces(Surface[] surfaces, List<Lamp> lamps) {
        this.surfaces = surfaces;
        this.lamps = lamps;
    }

    boolean isEmpty() {
        return surfaces.length == 0;
    }

    boolean looksLike(SectionSurfaces other) {
        if (surfaces.length != other.surfaces.length || !lamps.equals(other.lamps)) {
            return false;
        }
        for (int i = 0; i < surfaces.length; i++) {
            if (!surfaces[i].looksLike(other.surfaces[i])) {
                return false;
            }
        }
        return true;
    }

    long bytes() {
        return bytes(surfaces.length);
    }

    static long bytes(int surfaces) {
        return (long) CELLS * Integer.BYTES + (long) surfaces * BYTES_PER_SURFACE;
    }

    /** The {@code Surfaces} struct of traced_surfaces.glsl. */
    void write(long target) {
        MemoryUtil.memSet(target, 0, (long) CELLS * Integer.BYTES);
        for (int i = 0; i < surfaces.length; i++) {
            Surface surface = surfaces[i];
            long cell = target + (long) surface.cell * Integer.BYTES;
            int entry = MemoryUtil.memGetInt(cell);
            MemoryUtil.memPutInt(cell, (entry == 0 ? i << SIDES : entry) | 1 << surface.side);

            long record = target + (long) CELLS * Integer.BYTES + (long) i * BYTES_PER_SURFACE;
            MemoryUtil.memPutInt(record, surface.page);
            MemoryUtil.memPutInt(record + 4, surface.uvMin);
            MemoryUtil.memPutInt(record + 8, surface.uvMax);
            MemoryUtil.memPutInt(record + 12, surface.tint & 0xFFFFFF | surface.depth << 24);
            MemoryUtil.memPutInt(record + 16, surface.glow & 0xFFFFFF | surface.sky << 24);
        }
    }

    /** Whether a quad with these corners is flat along the axes and large enough. */
    static boolean canBeSurface(float[] corners) {
        int axis = flatAxis(corners);
        return axis >= 0 && extent(corners, (axis + 1) % 3) * extent(corners, (axis + 2) % 3) >= MIN_AREA;
    }

    private static int flatAxis(float[] corners) {
        for (int axis = 0; axis < 3; axis++) {
            if (extent(corners, axis) < 1.0e-3F) {
                return axis;
            }
        }
        return -1;
    }

    private static float extent(float[] corners, int axis) {
        float min = corners[axis];
        float max = min;
        for (int corner = 1; corner < 4; corner++) {
            min = Math.min(min, corners[corner * 3 + axis]);
            max = Math.max(max, corners[corner * 3 + axis]);
        }
        return max - min;
    }

    /** Collects surfaces from the quads of a section. */
    static final class Builder {
        private final Surface[][] cells = new Surface[CELLS][];
        private final List<Lamp> lamps = new ArrayList<>();
        private int count;

        void addLamp(Lamp lamp) {
            lamps.add(lamp);
        }

        /** Takes the corners like {@link OpaqueQuads#add}, for a quad of the block at {@code x}, {@code y} and {@code z}. */
        void add(int x, int y, int z, float[] corners, float[] uvs, int tint, int glow) {
            int axis = flatAxis(corners);
            if (axis < 0 || (x | y | z) >>> 4 != 0) {
                return;
            }

            int u = (axis + 1) % 3;
            int v = (axis + 2) % 3;
            float area = extent(corners, u) * extent(corners, v);
            if (area < MIN_AREA) {
                return;
            }

            float around = (corners[3 + u] - corners[u]) * (corners[6 + v] - corners[v]) - (corners[3 + v] - corners[v]) * (corners[6 + u] - corners[u]);
            boolean isPositive = around > 0;
            float inBlock = corners[axis] - (axis == 0 ? x : axis == 1 ? y : z);
            float depth = isPositive ? 1 - inBlock : inBlock;
            if (around == 0 || depth < -OUTSIDE_DEPTH || depth > 1) {
                return;
            }

            // the game's order of directions: down, up, north, south, west, east
            int direction = (axis == 0 ? 4 : axis == 1 ? 0 : 2) + (isPositive ? 1 : 0);
            boolean isOutside = depth < OUTSIDE_DEPTH;
            int side = isOutside ? direction : direction + INSIDE;
            int cell = y << 8 | z << 4 | x;
            Surface[] sides = cells[cell];
            if (sides == null) {
                sides = cells[cell] = new Surface[SIDES];
            }
            // the largest one stands for all, and the first one if there are layers like on the sides of grass
            if (sides[side] != null && sides[side].area >= area) {
                return;
            }
            if (sides[side] == null) {
                count++;
            }
            sides[side] = new Surface(cell, side, isOutside ? 0 : Math.round(depth * 255), pack(uvs, false), pack(uvs, true), tint & 0xFFFFFF, glow & 0xFFFFFF, area);
        }

        SectionSurfaces build() {
            if (count == 0 && lamps.isEmpty()) {
                return EMPTY;
            }
            Surface[] sorted = new Surface[count];
            int next = 0;
            for (Surface[] sides : cells) {
                if (sides != null) {
                    for (Surface surface : sides) {
                        if (surface != null) {
                            sorted[next++] = surface;
                        }
                    }
                }
            }
            return new SectionSurfaces(sorted, List.copyOf(lamps));
        }

        /** The lower or upper end of the texture coordinates. */
        private static int pack(float[] uvs, boolean isUpper) {
            float[] ends = {uvs[0], uvs[1]};
            for (int corner = 1; corner < 4; corner++) {
                for (int axis = 0; axis < 2; axis++) {
                    float value = uvs[corner * 2 + axis];
                    ends[axis] = isUpper ? Math.max(ends[axis], value) : Math.min(ends[axis], value);
                }
            }
            return Math.round(Math.clamp(ends[0], 0.0F, 1.0F) * 65535.0F) | Math.round(Math.clamp(ends[1], 0.0F, 1.0F) * 65535.0F) << 16;
        }
    }
}
