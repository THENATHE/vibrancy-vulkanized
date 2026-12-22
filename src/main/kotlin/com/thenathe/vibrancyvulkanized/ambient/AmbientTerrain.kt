package com.thenathe.vibrancyvulkanized.ambient

import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.logging.LogUtils
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.BindGroupLayout
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline
import com.mojang.renderpearl.api.pipeline.RenderPassLayout
import com.mojang.renderpearl.api.pipeline.ShaderType
import com.mojang.renderpearl.api.pipeline.UniformType
import com.thenathe.vibrancyvulkanized.rt.RayTracing
import net.minecraft.client.renderer.ShaderDefines
import net.minecraft.resources.Identifier
import net.typho.vibrancy.Vibrancy

/**
 * Has Sodium draw terrain with [AmbientLight]. Each of its pipelines gets a second version, whose shaders are Sodium's own
 * with a few lines added while they are loaded. That costs no additional draws, and light comes out right under fog, glass
 * and everything else Sodium does. With both effects off Sodium's pipelines are used as they are.
 *
 * If Sodium's shaders have changed so much that the lines have no place, or a driver rejects the result, the effects are off.
 * So they are while another mod has terrain drawn with a shader of its own, whose look would be lost.
 */
object AmbientTerrain {
    private val LOGGER = LogUtils.getLogger()

    private val shader = Vibrancy.id("ambient/sodium_terrain")
    /** The same with what it takes to look up ray traced light, which only some devices can compile. */
    private val tracedShader = Vibrancy.id("ambient/sodium_terrain_traced")

    private val common = BindGroupLayout.builder()
        .withUniform("u_Ambient", UniformType.UNIFORM_BUFFER)
        .withUniform("u_AmbientTable", UniformType.COMBINED_IMAGE_SAMPLER)
        .build()
    private val levels = BindGroupLayout.builder().withUniform("u_AmbientLevels", UniformType.COMBINED_IMAGE_SAMPLER).build()
    private val bounce = BindGroupLayout.builder().withUniform("u_AmbientBounce", UniformType.COMBINED_IMAGE_SAMPLER).build()

    private val traced = BindGroupLayout.builder().withUniform("u_TracedLight", UniformType.COMBINED_IMAGE_SAMPLER).build()

    private data class Key(val pipeline: RenderPipeline, val smooth: Boolean, val bounce: Boolean, val traced: Boolean)

    private val pipelines = HashMap<Key, RenderPipeline>()

    @Volatile
    var isBroken = false
        private set

    val isUnavailable: Boolean
        get() = isBroken || TerrainShader.owner != null

    /** The pipeline to draw with in place of Sodium's [pipeline], or null to leave it. */
    @JvmStatic
    fun replace(pipeline: RenderPipeline, subpass: RenderPassLayout.Subpass): CompiledRenderPipeline? {
        TerrainShader.follow(pipeline.shaders.values)

        if (isUnavailable || (!AmbientLight.isSmooth && !AmbientLight.hasBounce)) {
            return null
        }

        val key = Key(pipeline, AmbientLight.isSmooth, AmbientLight.hasBounce, AmbientLight.isTraced)
        val compiled = RenderSystem.getCompiledPipelineNullable(pipelines.getOrPut(key) { create(key) }, subpass)

        if (compiled == null && key.traced) {
            RayTracing.fail(IllegalStateException("the graphics driver rejected the shader for ray traced global illumination"))
            TracedIllumination.stop()
            return replace(pipeline, subpass)
        }

        if (compiled == null) {
            giveUp("terrain could not be drawn with them on ${RenderSystem.getDevice().deviceInfo.name()}")
        }

        return compiled
    }

    /** Resource packs can replace Sodium's shaders, so what didn't work with the last ones may do now. */
    fun retry() {
        isBroken = false
    }

    private fun giveUp(reason: String) {
        if (!isBroken) {
            isBroken = true
            LOGGER.error("(Vibrancy) Smooth vanilla light and global illumination are not available: {}", reason)
        }
    }

    private fun create(key: Key): RenderPipeline {
        val pipeline = key.pipeline
        val defines = pipeline.shaderDefines
        val flags = defines.flags().toMutableSet()
        val layouts = pipeline.bindGroupLayouts.toMutableList()
        layouts.add(common)

        if (key.smooth) {
            flags.add("SMOOTH_LIGHT")
            layouts.add(levels)
        }

        if (key.bounce) {
            flags.add("BOUNCED_LIGHT")
            layouts.add(bounce)
        }

        if (key.traced) {
            flags.add("TRACED_LIGHT")
            layouts.add(traced)
        }

        return RenderPipeline(
            pipeline.location.withSuffix(
                "/vibrancy_ambient" + (if (key.smooth) "_smooth" else "") + (if (key.bounce) "_bounce" else "") + (if (key.traced) "_traced" else "")
            ),
            pipeline.shaders.mapValues { if (key.traced) tracedShader else shader },
            ShaderDefines(defines.values(), flags),
            layouts,
            pipeline.colorTargetStates.toTypedArray(),
            pipeline.depthStencilState,
            pipeline.polygonMode,
            pipeline.isCull,
            pipeline.vertexFormatBindings.toTypedArray(),
            pipeline.primitiveTopology,
            pipeline.pushConstantSize()
        )
    }

    @JvmStatic
    fun bind(pass: RenderPass) {
        if (AmbientLight.isSmooth || AmbientLight.hasBounce) {
            AmbientLight.bind(pass)
        }
    }

    /** Called when the game looks up a shader. [find] returns the source of another one. */
    @JvmStatic
    fun source(id: Identifier, type: ShaderType, find: (Identifier, ShaderType) -> String?): String? {
        if (id != shader && id != tracedShader) {
            return null
        }

        val source = find(TerrainShader.SODIUM, type)
        val patched = source?.let { if (type == ShaderType.VERTEX) SodiumShaderPatch.vertex(it) else SodiumShaderPatch.fragment(it) }

        if (patched != null && id == tracedShader) {
            return SodiumShaderPatch.withAddresses(patched)
        }

        if (patched == null) {
            giveUp("this version of Sodium has different shaders")
        }

        return patched
    }
}
