package com.thenathe.vibrancyvulkanized.render;

import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

/** The part of the screen a box can cover. */
public record ScissorRect(int x, int y, int width, int height) {
    /**
     * Takes a cube around {@code x}, {@code y}, {@code z} in the space {@code viewProjection} transforms from. Returns the
     * whole screen if the cube reaches behind the camera, and null if it is not on screen.
     */
    public static @Nullable ScissorRect aroundCube(Matrix4fc viewProjection, float x, float y, float z, float halfSize, int screenWidth, int screenHeight) {
        float minX = Float.POSITIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        Vector4f corner = new Vector4f();

        for (int i = 0; i < 8; i++) {
            corner.set(
                    x + ((i & 1) == 0 ? -halfSize : halfSize),
                    y + ((i & 2) == 0 ? -halfSize : halfSize),
                    z + ((i & 4) == 0 ? -halfSize : halfSize),
                    1.0F);
            viewProjection.transform(corner);

            if (corner.w <= 0.01F) {
                return new ScissorRect(0, 0, screenWidth, screenHeight);
            }

            minX = Math.min(minX, corner.x / corner.w);
            minY = Math.min(minY, corner.y / corner.w);
            maxX = Math.max(maxX, corner.x / corner.w);
            maxY = Math.max(maxY, corner.y / corner.w);
        }

        int left = (int) Math.floor(toScreen(minX, screenWidth));
        int bottom = (int) Math.floor(toScreen(minY, screenHeight));
        int right = (int) Math.ceil(toScreen(maxX, screenWidth));
        int top = (int) Math.ceil(toScreen(maxY, screenHeight));

        return right <= left || top <= bottom ? null : new ScissorRect(left, bottom, right - left, top - bottom);
    }

    private static float toScreen(float position, int size) {
        return (Math.clamp(position, -1.0F, 1.0F) * 0.5F + 0.5F) * size;
    }
}
