package com.thenathe.vibrancyvulkanized.render

import com.mojang.renderpearl.api.commands.RenderPass
import com.thenathe.vibrancyvulkanized.VibrancySettings

/** Puts translucent surfaces into the depth buffer, so that only the nearest one in every pixel is lit. */
object TranslucentDepth {
    fun render(pass: RenderPass, frame: LightFrame) {
        if (VibrancySettings.translucentLightEnabled) {
            renderTerrain(pass, frame)
        }

        EntityGeometry.drawBatches(pass, { it.key.isTranslucent }, { LightPipelines.surfaceDepth(it) }) { batch ->
            if (batch.collect { it.isVisible }) {
                PushConstants.begin().vec4(0f, 0f, 0f, 0f).push(pass)
                batch.bindTexture(pass)
                QuadDraws.draw(pass)
            }
        }
    }

    private fun renderTerrain(pass: RenderPass, frame: LightFrame) {
        val pipeline = LightPipelines.surfaceDepth()

        if (!LightPipelines.use(pass, pipeline)) {
            return
        }

        BlockLightRenderer.bindTerrainTextures(pass)

        VisibleTerrain.draw(pass, pipeline, true) { region ->
            PushConstants.begin()
                .vec4(
                    (region.originX - frame.camera.intX).toFloat(),
                    (region.originY - frame.camera.intY).toFloat(),
                    (region.originZ - frame.camera.intZ).toFloat(),
                    0f
                )
                .push(pass)
        }
    }
}
