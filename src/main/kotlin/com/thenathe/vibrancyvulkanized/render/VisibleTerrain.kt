package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.IndexType
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion
import net.typho.vibrancy.Vibrancy
import net.typho.vibrancy.mixin.collection.DefaultChunkRendererAccessor
import net.typho.vibrancy.mixin.collection.SodiumWorldRendererAccessor
import net.typho.vibrancy.mixin.render.RenderSectionManagerAccessor

/**
 * Repeats the draws Sodium already has for this frame, which are the terrain that the camera sees. [pipeline] has to be
 * set. [setUp] is called for each region that has any, before its first draw.
 */
fun drawVisibleTerrain(pass: RenderPass, pipeline: RenderPipeline, translucent: Boolean, setUp: (RenderRegion) -> Unit) {
    val sectionManager = Vibrancy.getSectionManager() ?: return
    val chunkRenderer = (sectionManager as RenderSectionManagerAccessor).`vibrancy$chunkRenderer`() as? DefaultChunkRendererAccessor ?: return
    val hasSortedIndices = translucent && (SodiumWorldRenderer.instance() as SodiumWorldRendererAccessor).`vibrancy$useTranslucencySorting`()
    val drawContext = chunkRenderer.`vibrancy$drawContext`()

    if (!hasSortedIndices) {
        pass.setIndexBuffer(chunkRenderer.`vibrancy$sharedIndexBuffer`().bufferObject ?: return, IndexType.INT)
    }

    drawContext.setContext(pass, pipeline)

    for (renderList in sectionManager.renderLists.iterator(translucent)) {
        val region = renderList.region
        val resources = region.resources ?: continue
        var isSetUp = false

        for (terrainPass in if (translucent) Vibrancy.translucentPasses else Vibrancy.solidPasses) {
            if (region.getStorage(terrainPass) == null) {
                continue
            }

            val batch = region.getCachedBatch(terrainPass)

            if (batch.isEmpty) {
                continue
            }

            if (!isSetUp) {
                setUp(region)
                pass.setVertexBuffer(0, resources.geometryBuffer.slice())

                if (hasSortedIndices) {
                    pass.setIndexBuffer(resources.indexBuffer, IndexType.INT)
                }

                isSetUp = true
            }

            batch.draw(drawContext)
            Vibrancy.drawCallsThisFrame++
        }
    }

    drawContext.endDraw()
}
