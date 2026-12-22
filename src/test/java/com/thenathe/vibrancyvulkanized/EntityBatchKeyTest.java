package com.thenathe.vibrancyvulkanized;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.thenathe.vibrancyvulkanized.render.EntityBatch;
import java.lang.reflect.Proxy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Models in one batch are drawn with the same state, so whatever makes a difference to that has to be in the key. */
class EntityBatchKeyTest {
    private final VertexFormat format = VertexFormat.builder(0).addAttribute("Position", GpuFormat.RGB32_FLOAT).build();
    private final VertexFormat otherFormat = VertexFormat.builder(0).addAttribute("UV0", GpuFormat.RG32_FLOAT).build();
    private final GpuTextureView texture = stub(GpuTextureView.class);
    private final GpuSampler sampler = stub(GpuSampler.class);

    private static <T> T stub(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(EntityBatchKeyTest.class.getClassLoader(), new Class<?>[] {type}, (proxy, method, arguments) -> switch (method.getName()) {
            case "equals" -> proxy == arguments[0];
            case "hashCode" -> System.identityHashCode(proxy);
            default -> throw new UnsupportedOperationException(method.getName());
        }));
    }

    @Test
    @DisplayName("parts of different models share a batch")
    void partsOfDifferentModelsShareABatch() {
        EntityBatch.Key key = new EntityBatch.Key(format, texture, sampler, true, false);
        EntityBatch.Key same = new EntityBatch.Key(format, texture, sampler, true, false);

        assertEquals(key, same);
        assertEquals(key.hashCode(), same.hashCode());
    }

    @Test
    @DisplayName("nothing that is drawn differently shares a batch")
    void nothingDrawnDifferentlySharesABatch() {
        EntityBatch.Key key = new EntityBatch.Key(format, texture, sampler, true, false);

        assertNotEquals(key, new EntityBatch.Key(otherFormat, texture, sampler, true, false));
        assertNotEquals(key, new EntityBatch.Key(format, stub(GpuTextureView.class), sampler, true, false));
        assertNotEquals(key, new EntityBatch.Key(format, texture, stub(GpuSampler.class), true, false));
        assertNotEquals(key, new EntityBatch.Key(format, texture, sampler, false, false));
        assertNotEquals(key, new EntityBatch.Key(format, texture, sampler, true, true));
    }
}
