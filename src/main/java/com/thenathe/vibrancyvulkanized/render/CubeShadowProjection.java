package com.thenathe.vibrancyvulkanized.render;

/**
 * The CPU side of {@code shadow_map.glsl}: which of a light's six views a box can appear in. All coordinates are relative to
 * the light.
 */
public final class CubeShadowProjection {
    public static final int FACES = 6;
    /** Same as in the shader. */
    public static final int FACE_SIZE = 144;
    public static final int MAP_WIDTH = FACES * FACE_SIZE;

    private CubeShadowProjection() {
    }

    /** Faces in the order the shaders use: +X, -X, +Y, -Y, +Z, -Z. */
    public static int axis(int face) {
        return face / 2;
    }

    public static boolean isNegative(int face) {
        return face % 2 == 1;
    }

    /**
     * A view is a pyramid where the distance along its axis is at least the distance along both others, so a box can only
     * be outside of it if that holds for none of its points. Never returns false for a visible box.
     */
    public static boolean isInFace(int face, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        double depth;
        double lateralA;
        double lateralB;

        switch (axis(face)) {
            case 0 -> {
                depth = isNegative(face) ? -minX : maxX;
                lateralA = distanceToZero(minY, maxY);
                lateralB = distanceToZero(minZ, maxZ);
            }
            case 1 -> {
                depth = isNegative(face) ? -minY : maxY;
                lateralA = distanceToZero(minX, maxX);
                lateralB = distanceToZero(minZ, maxZ);
            }
            default -> {
                depth = isNegative(face) ? -minZ : maxZ;
                lateralA = distanceToZero(minX, maxX);
                lateralB = distanceToZero(minY, maxY);
            }
        }

        return depth > 0 && depth >= Math.max(lateralA, lateralB);
    }

    /** The faces that {@link #isInFace} is true for, one bit each. */
    public static int facesOf(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        int faces = 0;

        for (int face = 0; face < FACES; face++) {
            if (isInFace(face, minX, minY, minZ, maxX, maxY, maxZ)) {
                faces |= 1 << face;
            }
        }

        return faces;
    }

    public static boolean isInRadius(double radius, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        double x = distanceToZero(minX, maxX);
        double y = distanceToZero(minY, maxY);
        double z = distanceToZero(minZ, maxZ);

        return x * x + y * y + z * z <= radius * radius;
    }

    private static double distanceToZero(double min, double max) {
        return min <= 0 && max >= 0 ? 0 : Math.min(Math.abs(min), Math.abs(max));
    }
}
