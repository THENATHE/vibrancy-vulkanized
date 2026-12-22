package com.thenathe.vibrancyvulkanized.render

import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.BindGroupLayout
import org.joml.Matrix4fc

/** The sky light counterpart of [LightShadowProvider], see `sky_shadow_term.glsl`. */
interface SkyShadowProvider : AutoCloseable {
    val shaderDefine: String

    val bindGroupLayout: BindGroupLayout

    /** Null if the provider works on this device. */
    fun unavailableReason(): String?

    /**
     * Called before sky light is drawn and outside of render passes. [skyMatrix] turns directions so that the light comes
     * from -Z and scales the lit area to [-1, 1].
     */
    fun update(skyMatrix: Matrix4fc, frame: LightFrame)

    /** From positions relative to the camera's block to where they are in the last updated map. */
    val shadowMatrix: Matrix4fc

    fun bind(pass: RenderPass): Int

    override fun close()
}
