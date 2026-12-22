package com.thenathe.vibrancyvulkanized.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.IndexType;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;
import net.caffeinemc.mods.sodium.client.gpu.device.batch.MultiDrawBatch;
import net.caffeinemc.mods.sodium.client.gpu.device.context.DrawContext;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderList;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.typho.vibrancy.Vibrancy;
import net.typho.vibrancy.mixin.collection.DefaultChunkRendererAccessor;
import net.typho.vibrancy.mixin.collection.SodiumWorldRendererAccessor;
import net.typho.vibrancy.mixin.render.RenderSectionManagerAccessor;

/** Repeats the draws Sodium already has for this frame, which are the terrain that the camera sees. */
public final class VisibleTerrain {
    private VisibleTerrain() {
    }

    /** {@code pipeline} has to be set. {@code setUp} is called for each region that has any draws, before its first one. */
    public static void draw(RenderPass pass, RenderPipeline pipeline, boolean translucent, Consumer<RenderRegion> setUp) {
        RenderSectionManager sectionManager = Vibrancy.INSTANCE.getSectionManager();

        if (sectionManager == null || !(((RenderSectionManagerAccessor) sectionManager).vibrancy$chunkRenderer() instanceof DefaultChunkRendererAccessor chunkRenderer)) {
            return;
        }

        boolean hasSortedIndices = translucent && ((SodiumWorldRendererAccessor) SodiumWorldRenderer.instance()).vibrancy$useTranslucencySorting();
        DrawContext drawContext = chunkRenderer.vibrancy$drawContext();

        if (!hasSortedIndices) {
            GpuBuffer sharedIndices = chunkRenderer.vibrancy$sharedIndexBuffer().getBufferObject();

            if (sharedIndices == null) {
                return;
            }

            pass.setIndexBuffer(sharedIndices, IndexType.INT);
        }

        drawContext.setContext(pass, pipeline);

        List<TerrainRenderPass> terrainPasses = translucent ? Vibrancy.translucentPasses : Vibrancy.solidPasses;
        Iterator<ChunkRenderList> renderLists = sectionManager.getRenderLists().iterator(translucent);

        while (renderLists.hasNext()) {
            RenderRegion region = renderLists.next().getRegion();
            RenderRegion.DeviceResources resources = region.getResources();

            if (resources == null) {
                continue;
            }

            boolean isSetUp = false;

            for (TerrainRenderPass terrainPass : terrainPasses) {
                if (region.getStorage(terrainPass) == null) {
                    continue;
                }

                MultiDrawBatch batch = region.getCachedBatch(terrainPass);

                if (batch.isEmpty()) {
                    continue;
                }

                if (!isSetUp) {
                    setUp.accept(region);
                    pass.setVertexBuffer(0, resources.getGeometryBuffer().slice());

                    if (hasSortedIndices) {
                        pass.setIndexBuffer(resources.getIndexBuffer(), IndexType.INT);
                    }

                    isSetUp = true;
                }

                batch.draw(drawContext);
                Vibrancy.drawCallsThisFrame++;
            }
        }

        drawContext.endDraw();
    }
}
