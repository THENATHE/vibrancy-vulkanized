package net.typho.vibrancy.util;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.commands.RenderPassDescriptor;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.util.ArrayDeque;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.renderer.RenderPassLayouts;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

/** A depth texture, with a colour texture for the tint of translucent blocks if {@link #hasColor} is set. */
public final class ShadowMap implements AutoCloseable {
    private static final int MAX_FREE = 32;

    // (1, 1, 1, 0) leaves light as it is, since the equation is mix(light.rgb * tint.rgb, light.rgb, tint.a)
    private static final Vector4f NO_TINT = new Vector4f(1f, 1f, 1f, 0f);

    private static int count;
    private static @Nullable ShadowMap empty;

    public final int width;
    public final int height;
    public final boolean hasColor;
    private final TextureTarget target;

    public ShadowMap(int width, int height, boolean hasColor, String name) {
        this.width = width;
        this.height = height;
        this.hasColor = hasColor;
        target = new TextureTarget(name, width, height, hasColor ? GpuFormat.RGBA8_UNORM : null, GpuFormat.D32_FLOAT);
        count++;
    }

    /** How many there are at the moment. */
    public static int getCount() {
        return count;
    }

    /** Bound in place of a map that a light doesn't have, nothing in it casts a shadow. */
    public static ShadowMap getEmpty() {
        if (empty == null) {
            var map = new ShadowMap(1, 1, true, "Empty shadow map");
            map.update(() -> "Clear empty shadow map", pass -> {
            });
            empty = map;
        }

        return empty;
    }

    public GpuTextureView getDepth() {
        return target.getDepthTextureView();
    }

    public GpuTextureView getColor() {
        return target.getColorTextureView();
    }

    /** Clears the map and draws into it. */
    public void update(Supplier<String> label, Consumer<RenderPass> draw) {
        update(label, NO_TINT, draw);
    }

    public void update(Supplier<String> label, Vector4f clearColor, Consumer<RenderPass> draw) {
        var descriptor = RenderPassDescriptor.builder(label, hasColor ? RenderPassLayouts.COLOR_DEPTH : RenderPassLayouts.DEPTH_ONLY);

        if (hasColor) {
            descriptor.withAttachment(getColor(), clearColor);
        }

        descriptor.withAttachment(getDepth(), 0f);

        try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(descriptor.build())) {
            draw.accept(pass);
        }
    }

    @Override
    public void close() {
        count--;
        target.destroyBuffers();
    }

    /** Hands out maps of one size and keeps returned ones for the next light that needs one. */
    public static final class Pool implements AutoCloseable {
        private final int width;
        private final int height;
        private final boolean hasColor;
        private final String name;
        private final ArrayDeque<ShadowMap> free = new ArrayDeque<>();

        public Pool(int width, int height, boolean hasColor, String name) {
            this.width = width;
            this.height = height;
            this.hasColor = hasColor;
            this.name = name;
        }

        public ShadowMap acquire() {
            ShadowMap map = free.pollLast();
            return map == null ? new ShadowMap(width, height, hasColor, name) : map;
        }

        public void release(ShadowMap map) {
            if (free.size() < MAX_FREE) {
                free.addLast(map);
            } else {
                map.close();
            }
        }

        @Override
        public void close() {
            free.forEach(ShadowMap::close);
            free.clear();
        }
    }
}
