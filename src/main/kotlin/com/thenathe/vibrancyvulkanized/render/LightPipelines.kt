package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.VertexFormat
import com.mojang.logging.LogUtils
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.BindGroupLayout
import com.mojang.renderpearl.api.pipeline.BlendFactor
import com.mojang.renderpearl.api.pipeline.BlendFunction
import com.mojang.renderpearl.api.pipeline.ColorTargetState
import com.mojang.renderpearl.api.pipeline.CompareOp
import com.mojang.renderpearl.api.pipeline.DepthStencilState
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology
import com.mojang.renderpearl.api.pipeline.UniformType
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkMeshFormats
import net.typho.vibrancy.Vibrancy

/** All pipelines, created when first used. */
object LightPipelines {
    private val LOGGER = LogUtils.getLogger()

    private val blockTexture: BindGroupLayout = BindGroupLayout.builder().withUniform("u_BlockTex", UniformType.COMBINED_IMAGE_SAMPLER).build()
    private val materialTexture: BindGroupLayout = BindGroupLayout.builder().withUniform("u_MaterialTex", UniformType.COMBINED_IMAGE_SAMPLER).build()
    private val lightTexture: BindGroupLayout = BindGroupLayout.builder().withUniform("u_LightTex", UniformType.COMBINED_IMAGE_SAMPLER).build()
    private val sodiumGlobals: BindGroupLayout = BindGroupLayout.builder().withUniform("u_Globals", UniformType.UNIFORM_BUFFER).build()

    // drawn on top of geometry that is already there, the bias makes up for rounding differences
    private val lightDepth = DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false, 1f, 4f)
    private val additive = ColorTargetState(BlendFunction(BlendFactor.ONE, BlendFactor.ONE))

    private data class Key(val name: String, val variant: String, val format: VertexFormat)

    private val pipelines = HashMap<Key, RenderPipeline>()
    private val failed = HashSet<RenderPipeline>()

    private val terrainFormat: VertexFormat
        get() = ChunkMeshFormats.getCurrent().vertexFormat

    private fun getOrCreate(name: String, variant: String, format: VertexFormat, configure: RenderPipeline.Builder.() -> Unit): RenderPipeline =
        pipelines.getOrPut(Key(name, variant, format)) {
            val builder = RenderPipeline.builder()
                .withLocation(Vibrancy.id("$name/${variant.lowercase()}/${if (format == terrainFormat) "terrain" else "entity_${format.vertexSize}"}"))
                .withVertexShader(Vibrancy.id(name))
                .withFragmentShader(Vibrancy.id(name))
                .withVertexBinding(0, format)
                .withPrimitiveTopology(PrimitiveTopology.QUADS)
                .withBindGroupLayout(blockTexture)

            if (format == terrainFormat) {
                builder.withShaderDefine("TERRAIN")
            } else if (format.contains("Color")) {
                builder.withShaderDefine("HAS_COLOR")
            }

            builder.apply(configure).build()
        }

    /** Pass null for [format] to get the terrain version. */
    fun blockLight(shadows: LightShadowProvider, format: VertexFormat? = null) =
        getOrCreate("raytraced_light/render", shadows.shaderDefine, format ?: terrainFormat) {
            withShaderDefine(shadows.shaderDefine)
            withBindGroupLayout(materialTexture)
            withBindGroupLayout(sodiumGlobals)
            withBindGroupLayout(EntityShadowMaps.bindGroupLayout)
            withBindGroupLayout(shadows.bindGroupLayout)

            if (shadows.hasShadowData) {
                withShaderDefine("SHADOW_DATA")
            }

            // the game draws many entity models without culling
            withCull(format == null)
            withDepthStencilState(lightDepth)
            withColorTargetState(additive)
            withPushConstantSize((if (shadows.hasShadowData) 4 else 3) * PushConstants.VEC4)
        }

    fun blockLightShadowMap(writeColor: Boolean, format: VertexFormat? = null) =
        getOrCreate("raytraced_light/shadow_map", if (writeColor) "color" else "depth", format ?: terrainFormat) {
            if (writeColor) {
                withShaderDefine("WRITE_COLOR")
                withColorTargetState(ColorTargetState.DEFAULT)
            }

            withCull(true)
            withDepthStencilState(DepthStencilState.DEFAULT)
            withPushConstantSize(2 * PushConstants.VEC4)
        }

    fun subtleLight() =
        getOrCreate("subtle_light/render", "default", terrainFormat) {
            withBindGroupLayout(lightTexture)
            withBindGroupLayout(sodiumGlobals)
            withCull(true)
            withDepthStencilState(lightDepth)
            withColorTargetState(additive)
            withPushConstantSize(2 * PushConstants.VEC4)
        }

    fun skyLight(shadows: SkyShadowProvider) =
        getOrCreate("sky_light/render", shadows.shaderDefine, terrainFormat) {
            withShaderDefine(shadows.shaderDefine)
            withBindGroupLayout(sodiumGlobals)
            withBindGroupLayout(shadows.bindGroupLayout)
            withCull(true)
            withDepthStencilState(lightDepth)
            withColorTargetState(additive)
            withPushConstantSize(PushConstants.MAT4 + 3 * PushConstants.VEC4)
        }

    fun skyLightShadowMap(writeColor: Boolean, format: VertexFormat? = null) =
        getOrCreate("sky_light/shadow_map", if (writeColor) "color" else "depth", format ?: terrainFormat) {
            withFragmentShader(Vibrancy.id("raytraced_light/shadow_map"))

            if (writeColor) {
                withShaderDefine("WRITE_COLOR")
                withColorTargetState(ColorTargetState.DEFAULT)
            }

            withCull(false) // incomplete chunks at edge of render distance
            withDepthStencilState(DepthStencilState.DEFAULT)
            withPushConstantSize(PushConstants.MAT4 + PushConstants.VEC4)
        }

    /** Returns false if the driver rejected the pipeline, in which case whatever needed it is left out. */
    fun use(pass: RenderPass, pipeline: RenderPipeline): Boolean {
        val compiled = RenderSystem.getCompiledPipelineNullable(pipeline, pass.activeSubpass())

        if (compiled == null) {
            if (failed.add(pipeline)) {
                LOGGER.error("(Vibrancy) Pipeline {} could not be compiled on {}, the lights that need it are disabled", pipeline.location, RenderSystem.getDevice().deviceInfo.name())
            }

            return false
        }

        pass.setPipeline(compiled)
        return true
    }
}
