package com.thenathe.vibrancyvulkanized.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.thenathe.vibrancyvulkanized.VibrancySettings;

/** Puts translucent surfaces into the depth buffer, so that only the nearest one in every pixel is lit. */
public final class TranslucentDepth {
    private TranslucentDepth() {
    }

    public static void render(RenderPass pass, LightFrame frame) {
        if (VibrancySettings.translucentLightEnabled) {
            renderTerrain(pass, frame);
        }

        renderEntities(pass);
    }

    private static void renderEntities(RenderPass pass) {
        VertexFormat format = null;
        boolean isUsable = false;

        for (EntityBatch batch : EntityGeometry.getBatches()) {
            if (!batch.key.isTranslucent()) {
                continue;
            }

            if (batch.key.format() != format) {
                format = batch.key.format();
                isUsable = EntityGeometry.usePipeline(pass, LightPipelines.surfaceDepth(format));
            }

            if (!isUsable) {
                continue;
            }

            for (int part = 0; part < batch.size(); part++) {
                if (batch.entry(part).isVisible) {
                    batch.collect(part);
                }
            }

            if (!QuadDraws.isEmpty()) {
                PushConstants.begin().vec4(0.0F, 0.0F, 0.0F, 0.0F).push(pass);
                batch.bindTexture(pass);
                QuadDraws.draw(pass);
            }
        }
    }

    private static void renderTerrain(RenderPass pass, LightFrame frame) {
        RenderPipeline pipeline = LightPipelines.surfaceDepth(null);

        if (!LightPipelines.use(pass, pipeline)) {
            return;
        }

        BlockLightRenderer.bindTerrainTextures(pass);

        VisibleTerrain.draw(pass, pipeline, true, region -> PushConstants.begin()
                .vec4(
                        region.getOriginX() - frame.camera.intX,
                        region.getOriginY() - frame.camera.intY,
                        region.getOriginZ() - frame.camera.intZ,
                        0.0F)
                .push(pass));
    }
}
