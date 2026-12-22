package com.thenathe.vibrancyvulkanized.render;

import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;

/** The sky light counterpart of {@link LightShadowProvider}, see {@code sky_shadow_term.glsl}. */
public interface SkyShadowProvider extends AutoCloseable {
    String getShaderDefine();

    BindGroupLayout getBindGroupLayout();

    /** Null if the provider works on this device. */
    @Nullable String unavailableReason();

    /**
     * Called before sky light is drawn and outside of render passes. {@code skyMatrix} turns directions so that the light
     * comes from -Z and scales the lit area to [-1, 1].
     */
    void update(Matrix4fc skyMatrix, LightFrame frame);

    /** From positions relative to the camera's block to where they are in the last updated map. */
    Matrix4fc getShadowMatrix();

    int bind(RenderPass pass);

    @Override
    void close();
}
