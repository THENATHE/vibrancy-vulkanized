package com.thenathe.vibrancyvulkanized.rt;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Collects the opaque quads of a section and joins whole block faces that lie side by side into rectangles, since nothing
 * but their outline matters to a ray. Flat ground is one quad instead of 256 then, which makes the many rays that start
 * right above it a lot cheaper.
 */
final class OpaqueQuads {
    private static final int SIZE = 16;

    /** The faces of one plane that point the same way. */
    private static final class Plane {
        final int axis;
        final float position;
        /** Which end of the face each corner is at, along the two axes of the plane. Keeps the side the quad is seen from. */
        final boolean[] isUpper;
        final int[] rows = new int[SIZE];

        Plane(int axis, float position, boolean[] isUpper) {
            this.axis = axis;
            this.position = position;
            this.isUpper = isUpper;
        }
    }

    private final Map<Long, Plane> planes = new TreeMap<>();
    private final List<float[]> others = new ArrayList<>();

    /** Takes a quad as x, y and z of its four corners. */
    void add(float[] corners) {
        for (int axis = 0; axis < 3; axis++) {
            if (addFace(corners, axis)) {
                return;
            }
        }
        others.add(corners.clone());
    }

    private boolean addFace(float[] corners, int axis) {
        int u = (axis + 1) % 3;
        int v = (axis + 2) % 3;
        float position = corners[axis];
        float minU = Math.min(corners[u], corners[6 + u]);
        float minV = Math.min(corners[v], corners[6 + v]);
        if (minU != (int) minU || minV != (int) minV || minU < 0 || minV < 0 || minU >= SIZE || minV >= SIZE) {
            return false;
        }

        boolean[] isUpper = new boolean[8];
        for (int corner = 0; corner < 4; corner++) {
            float atU = corners[corner * 3 + u] - minU;
            float atV = corners[corner * 3 + v] - minV;
            if (corners[corner * 3 + axis] != position || atU != 0 && atU != 1 || atV != 0 && atV != 1) {
                return false;
            }
            isUpper[corner * 2] = atU == 1;
            isUpper[corner * 2 + 1] = atV == 1;
        }
        // from each corner to the next along one edge, and never back
        for (int corner = 0; corner < 4; corner++) {
            int next = (corner + 1) % 4;
            boolean alongU = isUpper[corner * 2] != isUpper[next * 2];
            boolean alongV = isUpper[corner * 2 + 1] != isUpper[next * 2 + 1];
            if (alongU == alongV || alongU != (isUpper[0] != isUpper[2]) == (corner % 2 == 0)) {
                return false;
            }
        }

        // the side it is seen from
        boolean isMirrored = (isUpper[0] != isUpper[2]) == (isUpper[0] == isUpper[1]);
        long key = ((long) axis << 1 | (isMirrored ? 1 : 0)) << 32 | Float.floatToIntBits(position) & 0xFFFFFFFFL;
        planes.computeIfAbsent(key, k -> new Plane(axis, position, isUpper)).rows[(int) minV] |= 1 << (int) minU;
        return true;
    }

    /** Everything that was added, with as few quads as a simple search finds. Can only be called once. */
    List<float[]> join() {
        List<float[]> quads = new ArrayList<>(others);
        for (Plane plane : planes.values()) {
            for (int v = 0; v < SIZE; v++) {
                while (plane.rows[v] != 0) {
                    int u = Integer.numberOfTrailingZeros(plane.rows[v]);
                    int width = Integer.numberOfTrailingZeros(~(plane.rows[v] >>> u));
                    int faces = (1 << width) - 1 << u;
                    int height = 0;
                    while (v + height < SIZE && (plane.rows[v + height] & faces) == faces) {
                        plane.rows[v + height] &= ~faces;
                        height++;
                    }
                    quads.add(rectangle(plane, u, v, width, height));
                }
            }
        }
        return quads;
    }

    private static float[] rectangle(Plane plane, int u, int v, int width, int height) {
        float[] corners = new float[12];
        for (int corner = 0; corner < 4; corner++) {
            corners[corner * 3 + plane.axis] = plane.position;
            corners[corner * 3 + (plane.axis + 1) % 3] = u + (plane.isUpper[corner * 2] ? width : 0);
            corners[corner * 3 + (plane.axis + 2) % 3] = v + (plane.isUpper[corner * 2 + 1] ? height : 0);
        }
        return corners;
    }
}
