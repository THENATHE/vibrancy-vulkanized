package com.thenathe.vibrancyvulkanized.render

import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.BindGroupLayout
import net.typho.vibrancy.storage.RaytracedLight

/**
 * Decides which points a block light reaches past terrain. The light itself (falloff, colour, specular, fog) and
 * [entity shadows][EntityShadowMaps] are the same for every provider, only the shader's `terrainShadow` differs.
 *
 * [ShadowMapProvider] works on every device and is the fallback for all others, also for single lights that another
 * provider isn't ready for.
 */
interface LightShadowProvider : AutoCloseable {
    /** Shader define that selects this provider's implementation in `shadow_term.glsl`. */
    val shaderDefine: String

    /** The fragment shader, for providers that need more from GLSL than all devices have. */
    val fragmentShader: String
        get() = "raytraced_light/render"

    /** The textures and buffers that implementation reads. */
    val bindGroupLayout: BindGroupLayout

    /**
     * Whether the shader has the `u_ShadowData` push constant, which [writeShadowData] fills. The light uses 64 of the 128
     * bytes that every device has.
     */
    val hasShadowData: Boolean
        get() = false

    /** Whether `terrainShadow` has the shadows of entities too, so that [EntityShadowMaps] are not needed. */
    val hasEntityShadows: Boolean
        get() = false

    /** Null if the provider works on this device. Checked once before it is used. */
    fun unavailableReason(): String?

    /**
     * Called every frame before any light is drawn and outside of render passes. [lights] is all this provider
     * should be ready for, nearest first, [visible] the ones about to be drawn.
     */
    fun update(lights: List<RaytracedLight>, visible: List<RaytracedLight>, frame: LightFrame)

    /** Until this is true, lights are drawn with [ShadowMapProvider], or not at all if this is that. */
    fun isReady(light: RaytracedLight): Boolean

    /** Binds what [bindGroupLayout] declares, and returns the flags to pass to the shader. */
    fun bind(pass: RenderPass, light: RaytracedLight): Int

    /** Has to write exactly one vec4 if [hasShadowData] is set. */
    fun writeShadowData(constants: PushConstants, light: RaytracedLight) {
    }

    /** Blocks near the light changed. */
    fun invalidate(light: RaytracedLight)

    /** The light is gone. */
    fun release(light: RaytracedLight)
}
