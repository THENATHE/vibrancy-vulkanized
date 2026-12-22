package com.thenathe.vibrancyvulkanized.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFactor;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.thenathe.vibrancyvulkanized.surface.SurfaceShading;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.caffeinemc.mods.sodium.client.SodiumClientMod;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkMeshFormats;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.typho.vibrancy.Vibrancy;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * All pipelines, created when first used. Where one can be had for a vertex format, passing null gets the version for
 * terrain.
 */
public final class LightPipelines {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final BindGroupLayout BLOCK_TEXTURE = sampler("u_BlockTex");
    private static final BindGroupLayout MATERIAL_TEXTURE = sampler("u_MaterialTex");
    private static final BindGroupLayout LIGHT_TEXTURE = sampler("u_LightTex");
    private static final BindGroupLayout ENTITY_LIGHT_TEXTURE = sampler("u_EntityLightTex");
    private static final BindGroupLayout SODIUM_GLOBALS = BindGroupLayout.builder().withUniform("u_Globals", UniformType.UNIFORM_BUFFER).build();
    private static final BindGroupLayout SECTION_TIMES = BindGroupLayout.builder()
            .withUniform("u_SectionTimeInfo", UniformType.TEXEL_BUFFER, GpuFormat.R32_SINT)
            .build();

    // drawn on top of geometry that is already there, the bias makes up for rounding differences
    private static final DepthStencilState LIGHT_DEPTH = new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false, 1.0F, 4.0F);
    // For light that comes from everywhere. It would add up where a face lies barely behind another, such as along the edges
    // of a model, so this only allows for as much as rounding makes out.
    private static final DepthStencilState EVEN_LIGHT_DEPTH = new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false, 0.0F, 8.0F);
    private static final ColorTargetState ADDITIVE = new ColorTargetState(new BlendFunction(BlendFactor.ONE, BlendFactor.ONE));

    // Brightens what is there without going past white. Sky light covers most of the screen, and pale blocks in the sun would
    // lose their texture otherwise.
    private static final ColorTargetState SCREEN = new ColorTargetState(new BlendFunction(BlendFactor.ONE_MINUS_DST_COLOR, BlendFactor.ONE));

    // the game and Sodium have one object for each format, and comparing two means going through all of their elements
    private static final Map<VertexFormat, Map<Variant, RenderPipeline>> pipelines = new IdentityHashMap<>();
    /** Rejected by the driver. The game only remembers those that worked and would compile these again for every draw. */
    private static final Set<RenderPipeline> failed = new HashSet<>();

    private LightPipelines() {
    }

    /**
     * What tells the pipelines of one vertex format apart. Asked for with every light, so it is made of what is there anyway
     * and only becomes text for the name of a new pipeline. {@code type} is what the shader is made for, such as a source of
     * shadows.
     */
    public record Variant(String shader, String type, boolean isTranslucent, boolean hasSphericalFog, String shading) {
        public Variant(String shader, String type) {
            this(shader, type, false, false, "");
        }

        @Override
        public String toString() {
            return type.toLowerCase(Locale.ROOT) + (isTranslucent ? "_translucent" : "") + (hasSphericalFog ? "_spherical_fog" : "") + shading;
        }
    }

    private static BindGroupLayout sampler(String name) {
        return BindGroupLayout.builder().withUniform(name, UniformType.COMBINED_IMAGE_SAMPLER).build();
    }

    private static VertexFormat terrainFormat() {
        return ChunkMeshFormats.getCurrent().getVertexFormat();
    }

    private static VertexFormat orTerrain(@Nullable VertexFormat format) {
        return format == null ? terrainFormat() : format;
    }

    private static @Nullable RenderPipeline find(Variant variant, VertexFormat format) {
        Map<Variant, RenderPipeline> variants = pipelines.get(format);
        return variants == null ? null : variants.get(variant);
    }

    /** For when {@link #find} has none. What every pipeline has in common, to be finished with {@link #add}. */
    private static RenderPipeline.Builder start(Variant variant, VertexFormat format) {
        boolean isTerrain = format.equals(terrainFormat());
        RenderPipeline.Builder builder = RenderPipeline.builder()
                .withLocation(Vibrancy.id(variant.shader + "/" + variant + "/" + (isTerrain ? "terrain" : "entity_" + format.getVertexSize())))
                .withVertexShader(Vibrancy.id(variant.shader))
                .withFragmentShader(Vibrancy.id(variant.shader))
                .withVertexBinding(0, format)
                .withPrimitiveTopology(PrimitiveTopology.QUADS)
                .withBindGroupLayout(BLOCK_TEXTURE);

        if (isTerrain) {
            builder.withShaderDefine("TERRAIN");
        } else if (format.contains("Color")) {
            builder.withShaderDefine("HAS_COLOR");
        }

        return builder;
    }

    private static RenderPipeline add(Variant variant, VertexFormat format, RenderPipeline.Builder builder) {
        RenderPipeline pipeline = builder.build();
        pipelines.computeIfAbsent(format, key -> new HashMap<>()).put(variant, pipeline);
        return pipeline;
    }

    /** What all lights need to match the surface that is already drawn. */
    private static void matchSurface(RenderPipeline.Builder builder, boolean translucent) {
        builder.withBindGroupLayout(SODIUM_GLOBALS);
        builder.withDepthStencilState(LIGHT_DEPTH);

        if (translucent) {
            builder.withShaderDefine("TRANSLUCENT");
        }

        if (hasSphericalFog()) {
            builder.withShaderDefine("USE_SPHERICAL_FOG");
        }
    }

    private static void matchTerrain(RenderPipeline.Builder builder, boolean translucent) {
        builder.withBindGroupLayout(SECTION_TIMES);

        if (translucent) {
            builder.withBindGroupLayout(BindGroupLayouts.WATER_MASK_SAMPLER);
        }
    }

    // changes with one of Sodium's settings
    private static boolean hasSphericalFog() {
        return SodiumClientMod.options().performance.useSphericalRenderFog;
    }

    private static Variant surfaceVariant(String shader, String type, boolean translucent, String shading) {
        return new Variant(shader, type, translucent, hasSphericalFog(), shading);
    }

    /** Textures of entities have no surface data. */
    private static String shading(@Nullable VertexFormat format, boolean translucent) {
        return format == null ? SurfaceShading.INSTANCE.variant(translucent) : "";
    }

    public static RenderPipeline blockLight(LightShadowProvider shadows, @Nullable VertexFormat format, boolean translucent) {
        Variant variant = surfaceVariant("raytraced_light/render", shadows.getShaderDefine(), translucent, shading(format, translucent));
        VertexFormat vertexFormat = orTerrain(format);
        RenderPipeline existing = find(variant, vertexFormat);

        if (existing != null) {
            return existing;
        }

        RenderPipeline.Builder builder = start(variant, vertexFormat);
        matchSurface(builder, translucent);

        if (format == null) {
            matchTerrain(builder, translucent);
        }

        builder.withFragmentShader(Vibrancy.id(shadows.getFragmentShader()));
        builder.withShaderDefine(shadows.getShaderDefine());
        builder.withBindGroupLayout(MATERIAL_TEXTURE);
        builder.withBindGroupLayout(EntityShadowMaps.getBindGroupLayout());
        builder.withBindGroupLayout(shadows.getBindGroupLayout());

        if (shadows.hasShadowData()) {
            builder.withShaderDefine("SHADOW_DATA");
        }

        // the game draws many entity models without culling
        builder.withCull(format == null);
        builder.withColorTargetState(ADDITIVE);

        if (format == null) {
            SurfaceShading.INSTANCE.configure(builder, translucent, BlendFactor.ONE);
        }

        builder.withPushConstantSize((shadows.hasShadowData() ? 5 : 4) * PushConstants.VEC4);
        return add(variant, vertexFormat, builder);
    }

    public static RenderPipeline blockLightShadowMap(boolean writeColor, @Nullable VertexFormat format) {
        Variant variant = new Variant("raytraced_light/shadow_map", writeColor ? "color" : "depth");
        VertexFormat vertexFormat = orTerrain(format);
        RenderPipeline existing = find(variant, vertexFormat);

        if (existing != null) {
            return existing;
        }

        RenderPipeline.Builder builder = start(variant, vertexFormat);

        if (writeColor) {
            builder.withShaderDefine("WRITE_COLOR");
            builder.withColorTargetState(ColorTargetState.DEFAULT);
        }

        builder.withCull(true);
        builder.withDepthStencilState(DepthStencilState.DEFAULT);
        builder.withPushConstantSize(2 * PushConstants.VEC4);
        return add(variant, vertexFormat, builder);
    }

    public static RenderPipeline subtleLight(boolean translucent) {
        Variant variant = surfaceVariant("subtle_light/render", "default", translucent, "");
        VertexFormat vertexFormat = terrainFormat();
        RenderPipeline existing = find(variant, vertexFormat);

        if (existing != null) {
            return existing;
        }

        RenderPipeline.Builder builder = start(variant, vertexFormat);
        matchSurface(builder, translucent);
        matchTerrain(builder, translucent);
        builder.withBindGroupLayout(LIGHT_TEXTURE);
        builder.withCull(true);
        builder.withColorTargetState(ADDITIVE);
        builder.withPushConstantSize(3 * PushConstants.VEC4);
        return add(variant, vertexFormat, builder);
    }

    public static RenderPipeline skyLight(SkyShadowProvider shadows, @Nullable VertexFormat format, boolean translucent) {
        Variant variant = surfaceVariant("sky_light/render", shadows.getShaderDefine(), translucent, shading(format, translucent));
        VertexFormat vertexFormat = orTerrain(format);
        RenderPipeline existing = find(variant, vertexFormat);

        if (existing != null) {
            return existing;
        }

        RenderPipeline.Builder builder = start(variant, vertexFormat);
        matchSurface(builder, translucent);

        if (format == null) {
            matchTerrain(builder, translucent);
        }

        builder.withShaderDefine(shadows.getShaderDefine());
        builder.withBindGroupLayout(shadows.getBindGroupLayout());
        builder.withCull(format == null);
        builder.withColorTargetState(SCREEN);

        if (format == null) {
            SurfaceShading.INSTANCE.configure(builder, translucent, BlendFactor.ONE_MINUS_DST_COLOR);
        }

        builder.withPushConstantSize(PushConstants.MAT4 + 3 * PushConstants.VEC4);
        return add(variant, vertexFormat, builder);
    }

    /** What terrain reflects of the sky, for when there is no light from it to be drawn along with. */
    public static RenderPipeline skySheen(boolean translucent) {
        Variant variant = surfaceVariant("sky_light/render", "sheen_only", translucent, shading(null, translucent));
        VertexFormat vertexFormat = terrainFormat();
        RenderPipeline existing = find(variant, vertexFormat);

        if (existing != null) {
            return existing;
        }

        RenderPipeline.Builder builder = start(variant, vertexFormat);
        matchSurface(builder, translucent);
        matchTerrain(builder, translucent);
        builder.withShaderDefine("SHEEN_ONLY");
        builder.withCull(true);
        builder.withColorTargetState(SCREEN);
        SurfaceShading.INSTANCE.configure(builder, translucent, BlendFactor.ONE_MINUS_DST_COLOR);
        builder.withPushConstantSize(PushConstants.MAT4 + 3 * PushConstants.VEC4);
        return add(variant, vertexFormat, builder);
    }

    /** Bounced light in colour. There is no terrain version, that has it in its own shader. */
    public static RenderPipeline entityIllumination(VertexFormat format, boolean translucent) {
        Variant variant = surfaceVariant("entity_illumination/render", "default", translucent, "");
        RenderPipeline existing = find(variant, format);

        if (existing != null) {
            return existing;
        }

        RenderPipeline.Builder builder = start(variant, format);
        matchSurface(builder, translucent);
        builder.withDepthStencilState(EVEN_LIGHT_DEPTH);
        builder.withBindGroupLayout(LIGHT_TEXTURE);
        builder.withBindGroupLayout(ENTITY_LIGHT_TEXTURE);
        builder.withCull(false);
        builder.withColorTargetState(ADDITIVE);
        builder.withPushConstantSize(PushConstants.VEC4);
        return add(variant, format, builder);
    }

    public static RenderPipeline skyLightShadowMap(boolean writeColor, @Nullable VertexFormat format) {
        Variant variant = new Variant("sky_light/shadow_map", writeColor ? "color" : "depth");
        VertexFormat vertexFormat = orTerrain(format);
        RenderPipeline existing = find(variant, vertexFormat);

        if (existing != null) {
            return existing;
        }

        RenderPipeline.Builder builder = start(variant, vertexFormat);
        builder.withFragmentShader(Vibrancy.id("raytraced_light/shadow_map"));

        if (writeColor) {
            builder.withShaderDefine("WRITE_COLOR");
            builder.withColorTargetState(ColorTargetState.DEFAULT);
        }

        builder.withCull(false); // incomplete chunks at edge of render distance
        builder.withDepthStencilState(DepthStencilState.DEFAULT);
        builder.withPushConstantSize(PushConstants.MAT4 + PushConstants.VEC4);
        return add(variant, vertexFormat, builder);
    }

    /** Writes only depth, for lights on translucent surfaces that the game keeps out of the depth buffer. */
    public static RenderPipeline surfaceDepth(@Nullable VertexFormat format) {
        Variant variant = surfaceVariant("surface_depth/render", "default", true, "");
        VertexFormat vertexFormat = orTerrain(format);
        RenderPipeline existing = find(variant, vertexFormat);

        if (existing != null) {
            return existing;
        }

        RenderPipeline.Builder builder = start(variant, vertexFormat);
        matchSurface(builder, true);

        if (format == null) {
            builder.withBindGroupLayout(BindGroupLayouts.WATER_MASK_SAMPLER);
        }

        builder.withCull(format == null);
        builder.withDepthStencilState(DepthStencilState.DEFAULT);
        builder.withColorTargetState(new ColorTargetState(Optional.empty(), ColorTargetState.WRITE_NONE));
        builder.withPushConstantSize(PushConstants.VEC4);
        return add(variant, vertexFormat, builder);
    }

    /** Returns false if the driver rejected the pipeline, in which case whatever needed it is left out. */
    public static boolean use(RenderPass pass, RenderPipeline pipeline) {
        if (failed.contains(pipeline)) {
            return false;
        }

        var compiled = RenderSystem.getCompiledPipelineNullable(pipeline, pass.activeSubpass());

        if (compiled == null) {
            if (SurfaceShading.INSTANCE.isUsedBy(pipeline)) {
                SurfaceShading.INSTANCE.giveUp();
            }

            failed.add(pipeline);
            LOGGER.error("(Vibrancy) Pipeline {} could not be compiled on {}, the lights that need it are disabled", pipeline.getLocation(), RenderSystem.getDevice().getDeviceInfo().name());
            return false;
        }

        pass.setPipeline(compiled);
        return true;
    }

    /** Resource packs can replace the shaders, so what was rejected before may work now. */
    public static void retry() {
        failed.clear();
    }
}
