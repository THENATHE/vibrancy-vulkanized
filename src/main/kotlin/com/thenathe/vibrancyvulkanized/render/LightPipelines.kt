package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.VertexFormat
import com.mojang.logging.LogUtils
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.BindGroupLayout
import com.mojang.renderpearl.api.pipeline.BlendFactor
import com.mojang.renderpearl.api.pipeline.BlendFunction
import com.mojang.renderpearl.api.pipeline.ColorTargetState
import com.mojang.renderpearl.api.pipeline.CompareOp
import com.mojang.renderpearl.api.pipeline.DepthStencilState
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology
import com.mojang.renderpearl.api.pipeline.UniformType
import com.thenathe.vibrancyvulkanized.surface.SurfaceShading
import net.caffeinemc.mods.sodium.client.SodiumClientMod
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkMeshFormats
import net.minecraft.client.renderer.BindGroupLayouts
import net.typho.vibrancy.Vibrancy
import java.util.IdentityHashMap
import java.util.Optional

/** All pipelines, created when first used. */
object LightPipelines {
    private val LOGGER = LogUtils.getLogger()

    private val blockTexture: BindGroupLayout = BindGroupLayout.builder().withUniform("u_BlockTex", UniformType.COMBINED_IMAGE_SAMPLER).build()
    private val materialTexture: BindGroupLayout = BindGroupLayout.builder().withUniform("u_MaterialTex", UniformType.COMBINED_IMAGE_SAMPLER).build()
    private val lightTexture: BindGroupLayout = BindGroupLayout.builder().withUniform("u_LightTex", UniformType.COMBINED_IMAGE_SAMPLER).build()
    private val entityLightTexture: BindGroupLayout = BindGroupLayout.builder().withUniform("u_EntityLightTex", UniformType.COMBINED_IMAGE_SAMPLER).build()
    private val sodiumGlobals: BindGroupLayout = BindGroupLayout.builder().withUniform("u_Globals", UniformType.UNIFORM_BUFFER).build()

    private val sectionTimes: BindGroupLayout = BindGroupLayout.builder().withUniform("u_SectionTimeInfo", UniformType.TEXEL_BUFFER, GpuFormat.R32_SINT).build()

    // drawn on top of geometry that is already there, the bias makes up for rounding differences
    private val lightDepth = DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false, 1f, 4f)
    // For light that comes from everywhere. It would add up where a face lies barely behind another, such as along the edges
    // of a model, so this only allows for as much as rounding makes out.
    private val evenLightDepth = DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false, 0f, 8f)
    private val additive = ColorTargetState(BlendFunction(BlendFactor.ONE, BlendFactor.ONE))

    // Brightens what is there without going past white. Sky light covers most of the screen, and pale blocks in the sun would
    // lose their texture otherwise.
    private val screen = ColorTargetState(BlendFunction(BlendFactor.ONE_MINUS_DST_COLOR, BlendFactor.ONE))

    /**
     * What tells the pipelines of one vertex format apart. Asked for with every light, so it is made of what is there anyway
     * and only becomes text for the name of a new pipeline.
     */
    internal data class Variant(
        val shader: String,
        /** What the shader is made for, such as a source of shadows. */
        val type: String,
        val isTranslucent: Boolean = false,
        val hasSphericalFog: Boolean = false,
        val shading: String = ""
    ) {
        override fun toString() =
            type.lowercase() + (if (isTranslucent) "_translucent" else "") + (if (hasSphericalFog) "_spherical_fog" else "") + shading
    }

    // the game and Sodium have one object for each format, and comparing two means going through all of their elements
    private val pipelines = IdentityHashMap<VertexFormat, HashMap<Variant, RenderPipeline>>()
    /** Rejected by the driver. The game only remembers those that worked and would compile these again for every draw. */
    private val failed = HashSet<RenderPipeline>()

    private val terrainFormat: VertexFormat
        get() = ChunkMeshFormats.getCurrent().vertexFormat

    private inline fun getOrCreate(variant: Variant, format: VertexFormat, configure: RenderPipeline.Builder.() -> Unit): RenderPipeline =
        pipelines.getOrPut(format) { HashMap() }.getOrPut(variant) {
            val builder = RenderPipeline.builder()
                .withLocation(Vibrancy.id("${variant.shader}/$variant/${if (format == terrainFormat) "terrain" else "entity_${format.vertexSize}"}"))
                .withVertexShader(Vibrancy.id(variant.shader))
                .withFragmentShader(Vibrancy.id(variant.shader))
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

    /** What all lights need to match the surface that is already drawn. */
    private fun RenderPipeline.Builder.onSurface(translucent: Boolean) {
        withBindGroupLayout(sodiumGlobals)
        withDepthStencilState(lightDepth)

        if (translucent) {
            withShaderDefine("TRANSLUCENT")
        }

        if (hasSphericalFog) {
            withShaderDefine("USE_SPHERICAL_FOG")
        }
    }

    private fun RenderPipeline.Builder.onTerrain(translucent: Boolean) {
        withBindGroupLayout(sectionTimes)

        if (translucent) {
            withBindGroupLayout(BindGroupLayouts.WATER_MASK_SAMPLER)
        }
    }

    // changes with one of Sodium's settings
    private val hasSphericalFog: Boolean
        get() = SodiumClientMod.options().performance.useSphericalRenderFog

    private fun surfaceVariant(shader: String, type: String, translucent: Boolean, shading: String = "") =
        Variant(shader, type, translucent, hasSphericalFog, shading)

    /** Textures of entities have no surface data. */
    private fun shading(format: VertexFormat?, translucent: Boolean) = if (format == null) SurfaceShading.variant(translucent) else ""

    /** Pass null for [format] to get the terrain version. */
    fun blockLight(shadows: LightShadowProvider, format: VertexFormat? = null, translucent: Boolean = false) =
        getOrCreate(surfaceVariant("raytraced_light/render", shadows.shaderDefine, translucent, shading(format, translucent)), format ?: terrainFormat) {
            onSurface(translucent)

            if (format == null) {
                onTerrain(translucent)
            }

            withFragmentShader(Vibrancy.id(shadows.fragmentShader))
            withShaderDefine(shadows.shaderDefine)
            withBindGroupLayout(materialTexture)
            withBindGroupLayout(EntityShadowMaps.bindGroupLayout)
            withBindGroupLayout(shadows.bindGroupLayout)

            if (shadows.hasShadowData) {
                withShaderDefine("SHADOW_DATA")
            }

            // the game draws many entity models without culling
            withCull(format == null)
            withColorTargetState(additive)

            if (format == null) {
                SurfaceShading.configure(this, translucent, BlendFactor.ONE)
            }

            withPushConstantSize((if (shadows.hasShadowData) 5 else 4) * PushConstants.VEC4)
        }

    fun blockLightShadowMap(writeColor: Boolean, format: VertexFormat? = null) =
        getOrCreate(Variant("raytraced_light/shadow_map", if (writeColor) "color" else "depth"), format ?: terrainFormat) {
            if (writeColor) {
                withShaderDefine("WRITE_COLOR")
                withColorTargetState(ColorTargetState.DEFAULT)
            }

            withCull(true)
            withDepthStencilState(DepthStencilState.DEFAULT)
            withPushConstantSize(2 * PushConstants.VEC4)
        }

    fun subtleLight(translucent: Boolean = false) =
        getOrCreate(surfaceVariant("subtle_light/render", "default", translucent), terrainFormat) {
            onSurface(translucent)
            onTerrain(translucent)
            withBindGroupLayout(lightTexture)
            withCull(true)
            withColorTargetState(additive)
            withPushConstantSize(3 * PushConstants.VEC4)
        }

    /** Pass null for [format] to get the terrain version. */
    fun skyLight(shadows: SkyShadowProvider, format: VertexFormat? = null, translucent: Boolean = false) =
        getOrCreate(surfaceVariant("sky_light/render", shadows.shaderDefine, translucent, shading(format, translucent)), format ?: terrainFormat) {
            onSurface(translucent)

            if (format == null) {
                onTerrain(translucent)
            }

            withShaderDefine(shadows.shaderDefine)
            withBindGroupLayout(shadows.bindGroupLayout)
            withCull(format == null)
            withColorTargetState(screen)

            if (format == null) {
                SurfaceShading.configure(this, translucent, BlendFactor.ONE_MINUS_DST_COLOR)
            }

            withPushConstantSize(PushConstants.MAT4 + 3 * PushConstants.VEC4)
        }

    /** What terrain reflects of the sky, for when there is no light from it to be drawn along with. */
    fun skySheen(translucent: Boolean) =
        getOrCreate(surfaceVariant("sky_light/render", "sheen_only", translucent, shading(null, translucent)), terrainFormat) {
            onSurface(translucent)
            onTerrain(translucent)
            withShaderDefine("SHEEN_ONLY")
            withCull(true)
            withColorTargetState(screen)
            SurfaceShading.configure(this, translucent, BlendFactor.ONE_MINUS_DST_COLOR)
            withPushConstantSize(PushConstants.MAT4 + 3 * PushConstants.VEC4)
        }

    /** Bounced light in colour. There is no terrain version, that has it in its own shader. */
    fun entityIllumination(format: VertexFormat, translucent: Boolean) =
        getOrCreate(surfaceVariant("entity_illumination/render", "default", translucent), format) {
            onSurface(translucent)
            withDepthStencilState(evenLightDepth)
            withBindGroupLayout(lightTexture)
            withBindGroupLayout(entityLightTexture)
            withCull(false)
            withColorTargetState(additive)
            withPushConstantSize(PushConstants.VEC4)
        }

    fun skyLightShadowMap(writeColor: Boolean, format: VertexFormat? = null) =
        getOrCreate(Variant("sky_light/shadow_map", if (writeColor) "color" else "depth"), format ?: terrainFormat) {
            withFragmentShader(Vibrancy.id("raytraced_light/shadow_map"))

            if (writeColor) {
                withShaderDefine("WRITE_COLOR")
                withColorTargetState(ColorTargetState.DEFAULT)
            }

            withCull(false) // incomplete chunks at edge of render distance
            withDepthStencilState(DepthStencilState.DEFAULT)
            withPushConstantSize(PushConstants.MAT4 + PushConstants.VEC4)
        }

    /** Writes only depth, for lights on translucent surfaces that the game keeps out of the depth buffer. */
    fun surfaceDepth(format: VertexFormat? = null) =
        getOrCreate(surfaceVariant("surface_depth/render", "default", true), format ?: terrainFormat) {
            onSurface(true)

            if (format == null) {
                withBindGroupLayout(BindGroupLayouts.WATER_MASK_SAMPLER)
            }

            withCull(format == null)
            withDepthStencilState(DepthStencilState.DEFAULT)
            withColorTargetState(ColorTargetState(Optional.empty(), ColorTargetState.WRITE_NONE))
            withPushConstantSize(PushConstants.VEC4)
        }

    /** Returns false if the driver rejected the pipeline, in which case whatever needed it is left out. */
    fun use(pass: RenderPass, pipeline: RenderPipeline): Boolean {
        if (pipeline in failed) {
            return false
        }

        val compiled = RenderSystem.getCompiledPipelineNullable(pipeline, pass.activeSubpass())

        if (compiled == null) {
            if (SurfaceShading.isUsedBy(pipeline)) {
                SurfaceShading.giveUp()
            }

            failed.add(pipeline)
            LOGGER.error("(Vibrancy) Pipeline {} could not be compiled on {}, the lights that need it are disabled", pipeline.location, RenderSystem.getDevice().deviceInfo.name())
            return false
        }

        pass.setPipeline(compiled)
        return true
    }

    /** Resource packs can replace the shaders, so what was rejected before may work now. */
    fun retry() {
        failed.clear()
    }
}
