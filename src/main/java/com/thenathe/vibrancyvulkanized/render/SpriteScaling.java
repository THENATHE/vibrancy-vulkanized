package com.thenathe.vibrancyvulkanized.render;

import com.mojang.blaze3d.platform.NativeImage;

public final class SpriteScaling {
    private SpriteScaling() {
    }

    /** Changes the size of every frame in {@code image} without mixing pixels, so that frames don't run into each other. */
    public static NativeImage scale(NativeImage image, int frameWidth, int frameHeight, int newFrameWidth, int newFrameHeight) {
        NativeImage scaled = new NativeImage(image.getWidth() / frameWidth * newFrameWidth, image.getHeight() / frameHeight * newFrameHeight, false);

        for (int y = 0; y < scaled.getHeight(); y++) {
            for (int x = 0; x < scaled.getWidth(); x++) {
                scaled.setPixel(x, y, image.getPixel(x * frameWidth / newFrameWidth, y * frameHeight / newFrameHeight));
            }
        }

        return scaled;
    }
}
