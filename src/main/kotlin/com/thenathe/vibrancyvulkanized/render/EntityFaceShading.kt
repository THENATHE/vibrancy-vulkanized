package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.pipeline.PipelineCache
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.thenathe.vibrancyvulkanized.VibrancySettings
import net.minecraft.client.renderer.ShaderDefines
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import java.util.stream.Stream

/**
 * The game makes the sides of entity models brighter or darker depending on where they face. Pipelines that do this have a
 * second version without it, which is chosen for each draw. The game's own pipelines stay as they are.
 */
object EntityFaceShading {
    private const val PER_FACE = "PER_FACE_LIGHTING"

    private val unshaded = ConcurrentHashMap<RenderPipeline, Optional<RenderPipeline>>()

    private val isRemoved: Boolean
        get() = VibrancySettings.enabled && VibrancySettings.removeFaceShading

    @JvmStatic
    fun choose(pipeline: RenderPipeline): RenderPipeline = if (isRemoved) unshadedVersion(pipeline) ?: pipeline else pipeline

    /** Has the versions compiled together with the game's pipelines instead of when they are first seen. */
    @JvmStatic
    fun addUnshaded(pipelines: Stream<PipelineCache.Key>): Stream<PipelineCache.Key> =
        if (isRemoved) {
            pipelines.flatMap { key ->
                val version = unshadedVersion(key.pipeline())
                if (version == null) Stream.of(key) else Stream.of(key, PipelineCache.Key(version, key.subpass()))
            }
        } else {
            pipelines
        }

    private fun unshadedVersion(pipeline: RenderPipeline): RenderPipeline? = unshaded.computeIfAbsent(pipeline) {
        val defines = it.shaderDefines

        if (PER_FACE !in defines.flags()) {
            return@computeIfAbsent Optional.empty()
        }

        Optional.of(RenderPipeline(
            it.location.withSuffix("/vibrancy_unshaded"),
            it.shaders,
            ShaderDefines(defines.values(), defines.flags() - PER_FACE + "NO_CARDINAL_LIGHTING"),
            it.bindGroupLayouts,
            it.colorTargetStates.toTypedArray(),
            it.depthStencilState,
            it.polygonMode,
            it.isCull,
            it.vertexFormatBindings.toTypedArray(),
            it.primitiveTopology,
            it.pushConstantSize()
        ))
    }.orElse(null)
}
