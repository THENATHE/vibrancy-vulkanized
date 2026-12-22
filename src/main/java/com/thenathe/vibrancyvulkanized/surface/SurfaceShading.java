package com.thenathe.vibrancyvulkanized.surface;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFactor;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import java.nio.ByteBuffer;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.material.FogType;
import net.typho.vibrancy.SkyLight;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

/**
 * Faux PBR and raking light. Both are part of the passes that already draw block and sky light on terrain, as variants of
 * their shaders with what is in {@code surface_shading.glsl}. With both off the shaders are the same as without them, and
 * nothing is kept in memory.
 */
public final class SurfaceShading {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final int UNIFORM_BYTES = 80;
    private static final String SHINE_DEFINE = "FAUX_PBR";
    private static final String RAKING_DEFINE = "RAKING_LIGHT";

    private static final BindGroupLayout BIND_GROUP_LAYOUT = BindGroupLayout.builder()
            .withUniform("u_SurfaceShading", UniformType.UNIFORM_BUFFER)
            .withUniform("u_SurfaceTex", UniformType.COMBINED_IMAGE_SAMPLER)
            .build();

    private static final ByteBuffer UNIFORM_DATA = MemoryUtil.memAlloc(UNIFORM_BYTES);
    private static GpuBuffer uniforms;
    private static SurfaceAtlas atlas;

    // what the atlas was made from
    private static GpuTextureView blockTexture;
    private static BlockStateModelSet models;
    private static Map<Identifier, SurfaceFiles.Change> changes;

    private static boolean isBroken;
    private static boolean hasSkySheen;

    private SurfaceShading() {
    }

    /** Whether surfaces reflect the sky at the moment, which doesn't need the sun or the moon to shine. */
    public static boolean hasSkySheen() {
        return hasSkySheen;
    }

    private static boolean isShiny() {
        return VibrancySettings.fauxPbrEnabled && atlas != null;
    }

    /** Glass and water have no relief. */
    private static boolean isRaked(boolean translucent) {
        return VibrancySettings.rakingLightEnabled && atlas != null && !translucent;
    }

    /** Tells apart the pipelines for each combination, empty if both are off. */
    public static String variant(boolean translucent) {
        if (isRaked(translucent)) {
            return isShiny() ? "_faux_pbr_raking_light" : "_raking_light";
        }

        return isShiny() ? "_faux_pbr" : "";
    }

    /**
     * Has to come after the pipeline's blending is set. Raking light also makes hollows darker than the game draws them, which
     * needs the alpha of the shader's output as a factor for the colour that is there.
     */
    public static void configure(RenderPipeline.Builder pipeline, boolean translucent, BlendFactor lightFactor) {
        boolean isShiny = isShiny();
        boolean isRaked = isRaked(translucent);

        if (isShiny) {
            pipeline.withShaderDefine(SHINE_DEFINE);
        }

        if (isRaked) {
            pipeline.withShaderDefine(RAKING_DEFINE);
            pipeline.withColorTargetState(new ColorTargetState(new BlendFunction(lightFactor, BlendFactor.SRC_ALPHA, BlendFactor.ZERO, BlendFactor.ONE)));
        }

        if (isShiny || isRaked) {
            pipeline.withBindGroupLayout(BIND_GROUP_LAYOUT);
        }
    }

    public static boolean isUsedBy(RenderPipeline pipeline) {
        var flags = pipeline.getShaderDefines().flags();
        return flags.contains(SHINE_DEFINE) || flags.contains(RAKING_DEFINE);
    }

    /** When a driver rejects one of the shaders. Lights are drawn without them from the next frame on. */
    public static void giveUp() {
        if (!isBroken) {
            isBroken = true;
            LOGGER.error("(Vibrancy) Faux PBR and raking light are not available on {}", RenderSystem.getDevice().getDeviceInfo().name());
        }
    }

    /** Resource packs can replace the shaders, so what was rejected before may work now. */
    public static void retry() {
        isBroken = false;
    }

    /** For everything that happens outside of render passes. Called after {@link SkyLight#prepare}. */
    public static void prepare() {
        if (isBroken || !(VibrancySettings.fauxPbrEnabled || VibrancySettings.rakingLightEnabled)) {
            close();
            return;
        }

        updateAtlas();
        writeUniforms();
    }

    private static void updateAtlas() {
        var minecraft = Minecraft.getInstance();
        var blocks = minecraft.getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
        var currentTexture = blocks.getTexture().textureView();
        var currentModels = minecraft.getModelManager().getBlockStateModelSet();

        if (atlas != null && blockTexture == currentTexture && models == currentModels && changes == SurfaceFiles.changes()) {
            return;
        }

        long start = System.nanoTime();

        if (atlas != null) {
            atlas.close();
        }

        atlas = new SurfaceAtlas(blocks);
        blockTexture = currentTexture;
        models = currentModels;
        changes = SurfaceFiles.changes();
        LOGGER.info("(Vibrancy) Worked out the surfaces of all blocks in {} ms", (System.nanoTime() - start) / 1_000_000);
    }

    private static void writeUniforms() {
        var level = Minecraft.getInstance().gameRenderer.gameRenderState().levelRenderState;
        var sky = level.skyRenderState;
        var camera = level.cameraRenderState;
        var skyColor = sky.skyColor;
        var glow = sky.sunriseAndSunsetColor;
        // The game only fills in the sky's colours where there is an overworld sky, and not before the
        // first frame of a world has been extracted.
        boolean isUnderSky = sky.skybox == DimensionType.Skybox.OVERWORLD
                && skyColor != null
                && glow != null
                && (camera.fogType == FogType.NONE || camera.fogType == FogType.ATMOSPHERIC);
        hasSkySheen = isShiny() && isUnderSky;

        if (uniforms == null) {
            uniforms = RenderSystem.getDevice().createBuffer(
                    () -> "Surface shading",
                    GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST,
                    UNIFORM_BYTES
            );
        }

        var horizon = camera.fogData.color;
        var light = SkyLight.getLightDirection();

        UNIFORM_DATA.clear();
        putVec4(VibrancySettings.fauxPbrStrength, VibrancySettings.rakingLightStrength, 0.0F, 0.0F);
        if (isUnderSky) {
            putVec4(skyColor.x(), skyColor.y(), skyColor.z(), 1.0F);
            putVec4(horizon.x, horizon.y, horizon.z, 0.0F);
            putVec4(glow.x(), glow.y(), glow.z(), Math.clamp(glow.w(), 0.0F, 1.0F));
        } else {
            putVec4(0.0F, 0.0F, 0.0F, 0.0F);
            putVec4(horizon.x, horizon.y, horizon.z, 0.0F);
            putVec4(0.0F, 0.0F, 0.0F, 0.0F);
        }
        putVec4(light.x, light.y, light.z, 0.0F);
        RenderSystem.getDevice().createCommandEncoder().writeToBuffer(uniforms.slice(), UNIFORM_DATA.flip());
    }

    private static void putVec4(float x, float y, float z, float w) {
        UNIFORM_DATA.putFloat(x).putFloat(y).putFloat(z).putFloat(w);
    }

    public static void bind(RenderPass pass) {
        if (atlas != null) {
            pass.setUniform("u_SurfaceShading", uniforms);
            pass.setUniform("u_SurfaceTex", atlas.view(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true));
        }
    }

    public static void close() {
        if (atlas != null) {
            atlas.close();
        }

        if (uniforms != null) {
            uniforms.close();
        }

        atlas = null;
        uniforms = null;
        blockTexture = null;
        models = null;
        changes = null;
        hasSkySheen = false;
    }
}
