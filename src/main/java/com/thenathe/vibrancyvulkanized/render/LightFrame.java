package com.thenathe.vibrancyvulkanized.render;

import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import org.joml.Matrix4fc;

/** What stays the same for all lights in a frame. */
public final class LightFrame {
    public final CameraTransform camera;
    public final Viewport viewport;
    /** From positions relative to the camera to clip space. */
    public final Matrix4fc viewProjection;
    public final int screenWidth;
    public final int screenHeight;
    public final long gameTime;
    public final float partialTick;

    private final long time = System.currentTimeMillis();

    public LightFrame(CameraTransform camera, Viewport viewport, Matrix4fc viewProjection, int screenWidth, int screenHeight, long gameTime, float partialTick) {
        this.camera = camera;
        this.viewport = viewport;
        this.viewProjection = viewProjection;
        this.screenWidth = screenWidth;
        this.screenHeight = screenHeight;
        this.gameTime = gameTime;
        this.partialTick = partialTick;
    }

    /** Sodium counts the times its sections were built at from here, see {@code section_fade.glsl}. */
    public float ageOf(RenderRegion region) {
        return time - region.getCreationTime();
    }
}
