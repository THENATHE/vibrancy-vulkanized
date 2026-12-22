package com.thenathe.vibrancyvulkanized;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thenathe.vibrancyvulkanized.render.ScissorRect;
import java.util.Random;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ScissorRectTest {
    // looks along -Z
    private final Matrix4f viewProjection = new Matrix4f().perspective(1.2F, 16.0F / 9, 0.05F, 500.0F);

    private @Nullable ScissorRect around(float x, float y, float z, float size) {
        return ScissorRect.aroundCube(viewProjection, x, y, z, size, 1600, 900);
    }

    @Test
    @DisplayName("covers every point of the cube on screen")
    void coversEveryPointOnScreen() {
        Random random = new Random(2);

        for (int cube = 0; cube < 2000; cube++) {
            float x = random.nextFloat() * 60 - 30;
            float y = random.nextFloat() * 60 - 30;
            float z = -random.nextFloat() * 60;
            float size = 1 + random.nextFloat() * 15;
            ScissorRect rect = around(x, y, z, size);

            for (int i = 0; i < 20; i++) {
                Vector4f point = new Vector4f(
                        x + (random.nextFloat() * 2 - 1) * size,
                        y + (random.nextFloat() * 2 - 1) * size,
                        z + (random.nextFloat() * 2 - 1) * size,
                        1.0F).mul(viewProjection);

                if (point.w > 0.05F) {
                    float pixelX = (point.x / point.w * 0.5F + 0.5F) * 1600;
                    float pixelY = (point.y / point.w * 0.5F + 0.5F) * 900;

                    if (pixelX > 0 && pixelX < 1600 && pixelY > 0 && pixelY < 900) {
                        assertNotNull(rect);
                        assertTrue(pixelX >= rect.x() - 0.01F && pixelX <= rect.x() + rect.width() + 0.01F);
                        assertTrue(pixelY >= rect.y() - 0.01F && pixelY <= rect.y() + rect.height() + 0.01F);
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("is the whole screen when the camera is inside")
    void isTheWholeScreenWhenTheCameraIsInside() {
        assertEquals(new ScissorRect(0, 0, 1600, 900), around(0, 0, -2, 16));
    }

    @Test
    @DisplayName("is nothing off to the side")
    void isNothingOffToTheSide() {
        assertNull(around(200, 0, -50, 5));
    }

    @Test
    @DisplayName("stays on screen")
    void staysOnScreen() {
        ScissorRect rect = around(20, 0, -30, 10);
        assertNotNull(rect);
        assertTrue(rect.x() >= 0 && rect.y() >= 0 && rect.x() + rect.width() <= 1600 && rect.y() + rect.height() <= 900);
    }
}
