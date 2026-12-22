package com.thenathe.vibrancyvulkanized;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mojang.blaze3d.platform.NativeImage;
import com.thenathe.vibrancyvulkanized.render.SpriteScaling;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SpriteScalingTest {
    /** Two frames below each other, every pixel with a colour of its own. */
    private static NativeImage frames(int width, int height) {
        NativeImage image = new NativeImage(width, height * 2, false);

        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < width; x++) {
                image.setPixel(x, y, color(x, y));
            }
        }

        return image;
    }

    private static int color(int x, int y) {
        return 0xFF000000 | x << 8 | y;
    }

    @Test
    @DisplayName("an overlay for a larger texture covers all of it")
    void anOverlayForALargerTextureCoversAllOfIt() {
        try (NativeImage image = frames(16, 16); NativeImage scaled = SpriteScaling.scale(image, 16, 16, 64, 64)) {
            assertEquals(64, scaled.getWidth());
            assertEquals(128, scaled.getHeight());
            assertEquals(color(0, 0), scaled.getPixel(3, 3));
            assertEquals(color(15, 15), scaled.getPixel(63, 63));
            assertEquals(color(0, 16), scaled.getPixel(0, 64));
            assertEquals(color(15, 31), scaled.getPixel(63, 127));
        }
    }

    @Test
    @DisplayName("frames stay apart at sizes that don't divide")
    void framesStayApartAtSizesThatDontDivide() {
        try (NativeImage image = frames(16, 16); NativeImage scaled = SpriteScaling.scale(image, 16, 16, 24, 24)) {
            assertEquals(48, scaled.getHeight());
            assertEquals(color(15, 15), scaled.getPixel(23, 23));
            assertEquals(color(0, 16), scaled.getPixel(0, 24));
        }

        try (NativeImage image = frames(32, 32); NativeImage scaled = SpriteScaling.scale(image, 32, 32, 16, 16)) {
            assertEquals(32, scaled.getHeight());
            assertEquals(color(30, 30), scaled.getPixel(15, 15));
            assertEquals(color(0, 32), scaled.getPixel(0, 16));
        }
    }
}
