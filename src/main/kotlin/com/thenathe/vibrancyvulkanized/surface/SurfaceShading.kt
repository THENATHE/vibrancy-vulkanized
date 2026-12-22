package com.thenathe.vibrancyvulkanized.surface

import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.logging.LogUtils
import com.mojang.renderpearl.api.buffers.GpuBuffer
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.BindGroupLayout
import com.mojang.renderpearl.api.pipeline.BlendFactor
import com.mojang.renderpearl.api.pipeline.BlendFunction
import com.mojang.renderpearl.api.pipeline.ColorTargetState
import com.mojang.renderpearl.api.pipeline.UniformType
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTextureView
import com.thenathe.vibrancyvulkanized.VibrancySettings
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.block.BlockStateModelSet
import net.minecraft.data.AtlasIds
import net.minecraft.resources.Identifier
import net.minecraft.world.level.dimension.DimensionType
import net.minecraft.world.level.material.FogType
import net.typho.vibrancy.SkyLight
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer

/**
 * Faux PBR and raking light. Both are part of the passes that already draw block and sky light on terrain, as variants of
 * their shaders with what is in `surface_shading.glsl`. With both off the shaders are the same as without them, and nothing
 * is kept in memory.
 */
object SurfaceShading {
    private val LOGGER = LogUtils.getLogger()

    private const val UNIFORM_BYTES = 80
    private const val SHINE_DEFINE = "FAUX_PBR"
    private const val RAKING_DEFINE = "RAKING_LIGHT"

    private val bindGroupLayout: BindGroupLayout = BindGroupLayout.builder()
        .withUniform("u_SurfaceShading", UniformType.UNIFORM_BUFFER)
        .withUniform("u_SurfaceTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .build()

    private val uniformData: ByteBuffer = MemoryUtil.memAlloc(UNIFORM_BYTES)
    private var uniforms: GpuBuffer? = null
    private var atlas: SurfaceAtlas? = null

    // what the atlas was made from
    private var blockTexture: GpuTextureView? = null
    private var models: BlockStateModelSet? = null
    private var changes: Map<Identifier, SurfaceFiles.Change>? = null

    private var isBroken = false

    /** Whether surfaces reflect the sky at the moment, which doesn't need the sun or the moon to shine. */
    var hasSkySheen = false
        private set

    private val isShiny: Boolean
        get() = VibrancySettings.fauxPbrEnabled && atlas != null

    private val isRaked: Boolean
        get() = VibrancySettings.rakingLightEnabled && atlas != null

    /** Tells apart the pipelines for each combination, empty if both are off. */
    fun variant(translucent: Boolean): String {
        val isRelief = isRaked && !translucent

        return when {
            isShiny && isRelief -> "_faux_pbr_raking_light"
            isShiny -> "_faux_pbr"
            isRelief -> "_raking_light"
            else -> ""
        }
    }

    /**
     * Has to come after the pipeline's blending is set. Raking light also makes hollows darker than the game draws them, which
     * needs the alpha of the shader's output as a factor for the colour that is there. Glass and water have no relief.
     */
    fun configure(pipeline: RenderPipeline.Builder, translucent: Boolean, lightFactor: BlendFactor) {
        if (isShiny) {
            pipeline.withShaderDefine(SHINE_DEFINE)
        }

        if (isRaked && !translucent) {
            pipeline.withShaderDefine(RAKING_DEFINE)
            pipeline.withColorTargetState(ColorTargetState(BlendFunction(lightFactor, BlendFactor.SRC_ALPHA, BlendFactor.ZERO, BlendFactor.ONE)))
        }

        if (isShiny || (isRaked && !translucent)) {
            pipeline.withBindGroupLayout(bindGroupLayout)
        }
    }

    fun isUsedBy(pipeline: RenderPipeline) = pipeline.shaderDefines.flags().any { it == SHINE_DEFINE || it == RAKING_DEFINE }

    /** When a driver rejects one of the shaders. Lights are drawn without them from the next frame on. */
    fun giveUp() {
        if (!isBroken) {
            isBroken = true
            LOGGER.error("(Vibrancy) Faux PBR and raking light are not available on {}", RenderSystem.getDevice().deviceInfo.name())
        }
    }

    /** Resource packs can replace the shaders, so what was rejected before may work now. */
    fun retry() {
        isBroken = false
    }

    /** For everything that happens outside of render passes. Called after [SkyLight.prepare]. */
    fun prepare() {
        if (isBroken || !(VibrancySettings.fauxPbrEnabled || VibrancySettings.rakingLightEnabled)) {
            close()
            return
        }

        updateAtlas()
        writeUniforms()
    }

    private fun updateAtlas() {
        val minecraft = Minecraft.getInstance()
        val blocks = minecraft.atlasManager.getAtlasOrThrow(AtlasIds.BLOCKS)
        val currentModels = minecraft.modelManager.blockStateModelSet

        if (atlas == null || blockTexture !== blocks.texture.textureView() || models !== currentModels || changes !== SurfaceFiles.changes) {
            val start = System.nanoTime()
            atlas?.close()
            atlas = SurfaceAtlas(blocks)
            blockTexture = blocks.texture.textureView()
            models = currentModels
            changes = SurfaceFiles.changes
            LOGGER.info("(Vibrancy) Worked out the surfaces of all blocks in {} ms", (System.nanoTime() - start) / 1_000_000)
        }
    }

    private fun writeUniforms() {
        val level = Minecraft.getInstance().gameRenderer.gameRenderState().levelRenderState
        val sky = level.skyRenderState
        val camera = level.cameraRenderState
        val isUnderSky = sky.skybox == DimensionType.Skybox.OVERWORLD && (camera.fogType == FogType.NONE || camera.fogType == FogType.ATMOSPHERIC)
        hasSkySheen = isShiny && isUnderSky

        val horizon = camera.fogData.color
        val glow = sky.sunriseAndSunsetColor
        val light = SkyLight.getLightDirection()
        val buffer = uniforms ?: RenderSystem.getDevice().createBuffer(
            { "Surface shading" },
            GpuBuffer.USAGE_UNIFORM or GpuBuffer.USAGE_COPY_DST,
            UNIFORM_BYTES.toLong()
        ).also { uniforms = it }

        uniformData.clear()
        uniformData.vec4(VibrancySettings.fauxPbrStrength, VibrancySettings.rakingLightStrength, 0f, 0f)
        uniformData.vec4(sky.skyColor.x(), sky.skyColor.y(), sky.skyColor.z(), if (isUnderSky) 1f else 0f)
        uniformData.vec4(horizon.x, horizon.y, horizon.z, 0f)
        uniformData.vec4(glow.x(), glow.y(), glow.z(), glow.w().coerceIn(0f, 1f))
        uniformData.vec4(light.x, light.y, light.z, 0f)
        RenderSystem.getDevice().createCommandEncoder().writeToBuffer(buffer.slice(), uniformData.flip())
    }

    private fun ByteBuffer.vec4(x: Float, y: Float, z: Float, w: Float) {
        putFloat(x).putFloat(y).putFloat(z).putFloat(w)
    }

    fun bind(pass: RenderPass) {
        val atlas = atlas ?: return
        pass.setUniform("u_SurfaceShading", uniforms!!)
        pass.setUniform("u_SurfaceTex", atlas.view, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true))
    }

    fun close() {
        atlas?.close()
        uniforms?.close()
        atlas = null
        uniforms = null
        blockTexture = null
        models = null
        changes = null
        hasSkySheen = false
    }
}
