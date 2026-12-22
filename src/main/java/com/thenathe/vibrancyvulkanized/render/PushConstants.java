package com.thenathe.vibrancyvulkanized.render;

import com.mojang.renderpearl.api.commands.RenderPass;
import java.nio.ByteBuffer;
import org.joml.Matrix4fc;
import org.lwjgl.system.MemoryUtil;

/**
 * Writes blocks made of only vec4 and mat4, which every GLSL layout packs the same way. There is a single one of these, which
 * {@link #begin} hands out again for every draw.
 */
public final class PushConstants {
    public static final int VEC4 = 16;
    public static final int MAT4 = 64;

    private static final PushConstants INSTANCE = new PushConstants();

    private final ByteBuffer buffer = MemoryUtil.memAlloc(128);

    private PushConstants() {
    }

    public static PushConstants begin() {
        INSTANCE.buffer.clear();
        return INSTANCE;
    }

    public PushConstants vec4(float x, float y, float z, float w) {
        buffer.putFloat(x).putFloat(y).putFloat(z).putFloat(w);
        return this;
    }

    /** A uvec4 of two 64 bit values, low halves first. */
    public PushConstants longs(long a, long b) {
        buffer.putInt((int) a).putInt((int) (a >>> 32)).putInt((int) b).putInt((int) (b >>> 32));
        return this;
    }

    public PushConstants mat4(Matrix4fc matrix) {
        matrix.get(buffer);
        buffer.position(buffer.position() + MAT4);
        return this;
    }

    /** Has to be repeated after every pipeline change. */
    public void push(RenderPass pass) {
        pass.pushConstants(buffer.flip());
    }
}
