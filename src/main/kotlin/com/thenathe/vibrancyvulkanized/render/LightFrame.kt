package com.thenathe.vibrancyvulkanized.render

import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport
import org.joml.Matrix4fc

/** What stays the same for all lights in a frame. */
class LightFrame(
    @JvmField
    val camera: CameraTransform,
    @JvmField
    val viewport: Viewport,
    /** From positions relative to the camera to clip space. */
    @JvmField
    val viewProjection: Matrix4fc,
    @JvmField
    val screenWidth: Int,
    @JvmField
    val screenHeight: Int,
    @JvmField
    val gameTime: Long,
    @JvmField
    val partialTick: Float
) {
    private val time = System.currentTimeMillis()

    /** Sodium counts the times its sections were built at from here, see `section_fade.glsl`. */
    fun ageOf(region: RenderRegion) = (time - region.creationTime).toFloat()
}
