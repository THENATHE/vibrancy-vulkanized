package com.thenathe.vibrancyvulkanized.render

import com.mojang.renderpearl.api.commands.RenderPass
import org.joml.Matrix4fc
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer

/** Writes blocks made of only vec4 and mat4, which every GLSL layout packs the same way. */
object PushConstants {
    const val VEC4 = 16
    const val MAT4 = 64

    private val buffer: ByteBuffer = MemoryUtil.memAlloc(128)

    fun begin(): PushConstants {
        buffer.clear()
        return this
    }

    fun vec4(x: Float, y: Float, z: Float, w: Float): PushConstants {
        buffer.putFloat(x).putFloat(y).putFloat(z).putFloat(w)
        return this
    }

    /** A uvec4 of two 64 bit values, low halves first. */
    fun longs(a: Long, b: Long): PushConstants {
        buffer.putInt(a.toInt()).putInt((a ushr 32).toInt()).putInt(b.toInt()).putInt((b ushr 32).toInt())
        return this
    }

    fun mat4(matrix: Matrix4fc): PushConstants {
        matrix.get(buffer)
        buffer.position(buffer.position() + MAT4)
        return this
    }

    /** Has to be repeated after every pipeline change. */
    fun push(pass: RenderPass) {
        pass.pushConstants(buffer.flip())
    }
}
