package net.typho.vibrancy.util

import com.mojang.blaze3d.pipeline.TextureTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.commands.RenderPassDescriptor
import com.mojang.renderpearl.api.textures.GpuTextureView
import net.minecraft.client.renderer.RenderPassLayouts
import org.joml.Vector4f

/** A depth texture, with a colour texture for the tint of translucent blocks if [hasColor] is set. */
class ShadowMap(
    @JvmField
    val width: Int,
    @JvmField
    val height: Int,
    @JvmField
    val hasColor: Boolean,
    name: String
) : AutoCloseable {
    private val target = TextureTarget(name, width, height, if (hasColor) GpuFormat.RGBA8_UNORM else null, GpuFormat.D32_FLOAT)

    val depth: GpuTextureView
        get() = target.depthTextureView!!
    val color: GpuTextureView
        get() = target.colorTextureView!!

    init {
        count++
    }

    /** Clears the map and draws into it. */
    @JvmOverloads
    fun update(label: () -> String, clearColor: Vector4f = NO_TINT, draw: (RenderPass) -> Unit) {
        val descriptor = RenderPassDescriptor.builder(label, if (hasColor) RenderPassLayouts.COLOR_DEPTH else RenderPassLayouts.DEPTH_ONLY)

        if (hasColor) {
            descriptor.withAttachment(color, clearColor)
        }

        descriptor.withAttachment(depth, 0f)
        RenderSystem.getDevice().createCommandEncoder().createRenderPass(descriptor.build()).use(draw)
    }

    override fun close() {
        count--
        target.destroyBuffers()
    }

    /** Hands out maps of one size and keeps returned ones for the next light that needs one. */
    class Pool(
        private val width: Int,
        private val height: Int,
        private val hasColor: Boolean,
        private val name: String
    ) : AutoCloseable {
        private val free = ArrayDeque<ShadowMap>()

        fun acquire() = free.removeLastOrNull() ?: ShadowMap(width, height, hasColor, name)

        fun release(map: ShadowMap) {
            if (free.size < MAX_FREE) {
                free.addLast(map)
            } else {
                map.close()
            }
        }

        override fun close() {
            free.forEach { it.close() }
            free.clear()
        }
    }

    companion object {
        private const val MAX_FREE = 32

        // (1, 1, 1, 0) leaves light as it is, since the equation is mix(light.rgb * tint.rgb, light.rgb, tint.a)
        private val NO_TINT = Vector4f(1f, 1f, 1f, 0f)

        var count = 0
            private set

        /** Bound in place of a map that a light doesn't have, nothing in it casts a shadow. */
        @JvmStatic
        val empty by lazy {
            ShadowMap(1, 1, true, "Empty shadow map").also { map -> map.update({ "Clear empty shadow map" }) { } }
        }
    }
}
