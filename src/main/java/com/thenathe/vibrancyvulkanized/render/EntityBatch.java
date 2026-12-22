package com.thenathe.vibrancyvulkanized.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.StagedVertexBuffer;

/**
 * Parts of models that only differ in their vertices, so that one bind is enough for all of them and any selection can go
 * into a single call. Their order doesn't matter: light is added up, and shadow maps keep what is nearest.
 */
public final class EntityBatch {
    /**
     * Formats, textures and samplers are compared by identity, as the game has one object for each. What is translucent is
     * drawn after everything solid and blended with it, and what casts a tint lets light through where it is translucent.
     */
    public record Key(VertexFormat format, GpuTextureView texture, GpuSampler sampler, boolean isTranslucent, boolean castsTint) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Key key
                    && format == key.format
                    && texture == key.texture
                    && sampler == key.sampler
                    && isTranslucent == key.isTranslucent
                    && castsTint == key.castsTint;
        }

        @Override
        public int hashCode() {
            int hash = System.identityHashCode(texture);
            hash = hash * 31 + System.identityHashCode(format);
            hash = hash * 31 + System.identityHashCode(sampler);
            return hash * 4 + (isTranslucent ? 2 : 0) + (castsTint ? 1 : 0);
        }
    }

    public final Key key;
    private final boolean hasLightLevel;
    private GpuTextureView material;

    // one of each for every part
    private final List<EntityGeometry.Entry> entries = new ArrayList<>();
    private final List<StagedVertexBuffer.Draw> stagedDraws = new ArrayList<>();
    private int[] indexCounts = new int[16];
    private int[] baseVertices = new int[16];

    public EntityBatch(Key key) {
        this.key = key;
        hasLightLevel = key.format.contains("UV2");
    }

    /** The alpha from which it stops light entirely. */
    public float getShadowCutoff() {
        return key.castsTint ? EntityGeometry.TINT_CUTOFF : EntityGeometry.CUTOUT;
    }

    /** Whether models say how bright it is where they are. Without that there is no telling how bright it is already, or whether the sky is above it. */
    public boolean hasLightLevel() {
        return hasLightLevel;
    }

    public int size() {
        return entries.size();
    }

    public EntityGeometry.Entry entry(int part) {
        return entries.get(part);
    }

    void add(EntityGeometry.Entry entry, StagedVertexBuffer.Draw draw) {
        entries.add(entry);
        stagedDraws.add(draw);
    }

    /** Looks up where the vertices ended up. Outside of render passes, as the material can be a texture that isn't loaded yet. */
    void onUploaded() {
        int size = size();

        if (indexCounts.length < size) {
            indexCounts = new int[size * 2];
            baseVertices = new int[size * 2];
        }

        for (int part = 0; part < size; part++) {
            StagedVertexBuffer.Draw draw = stagedDraws.get(part);
            indexCounts[part] = draw.indexCount;
            baseVertices[part] = draw.vertexOffset / key.format.getVertexSize();
            QuadIndices.require(draw.indexCount);
        }

        stagedDraws.clear();
        material = EntityMaterials.of(key.texture);
    }

    void clear() {
        entries.clear();
        stagedDraws.clear();
    }

    public void bindTexture(RenderPass pass) {
        pass.setUniform("u_BlockTex", key.texture, key.sampler);
    }

    public void bindMaterial(RenderPass pass) {
        pass.setUniform("u_MaterialTex", material, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
    }

    /** Adds one of the parts to {@link QuadDraws}, which draws all that were chosen at once. */
    public void collect(int part) {
        QuadDraws.add(indexCounts[part], baseVertices[part]);
    }
}
