package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.platform.NativeImage

object SpriteScaling {
    /** Changes the size of every frame in [image] without mixing pixels, so that frames don't run into each other. */
    fun scale(image: NativeImage, frameWidth: Int, frameHeight: Int, newFrameWidth: Int, newFrameHeight: Int): NativeImage {
        val scaled = NativeImage(image.width / frameWidth * newFrameWidth, image.height / frameHeight * newFrameHeight, false)

        for (y in 0 until scaled.height) {
            for (x in 0 until scaled.width) {
                scaled.setPixel(x, y, image.getPixel(x * frameWidth / newFrameWidth, y * frameHeight / newFrameHeight))
            }
        }

        return scaled
    }
}
