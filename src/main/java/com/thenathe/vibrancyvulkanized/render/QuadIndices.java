package com.thenathe.vibrancyvulkanized.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;

/** The game's shared index buffer for quads. Growing it replaces the buffer, so that has to happen before a pass uses it. */
public final class QuadIndices {
    private static int capacity = 6;

    private QuadIndices() {
    }

    public static void require(int indexCount) {
        capacity = Math.max(capacity, indexCount);
    }

    /** Call after everything has been collected and before the first render pass. */
    public static void upload() {
        RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).getBuffer(capacity);
    }

    public static void bind(RenderPass pass) {
        RenderSystem.AutoStorageIndexBuffer indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        pass.setIndexBuffer(indices.getBuffer(), indices.type());
    }
}
