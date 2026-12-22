package com.thenathe.vibrancyvulkanized.ambient;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.thenathe.vibrancyvulkanized.rt.RayTracing;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.function.BiFunction;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.resources.Identifier;
import net.typho.vibrancy.Vibrancy;
import org.slf4j.Logger;

/**
 * Has Sodium draw terrain with {@link AmbientLight}. Each of its pipelines gets a second version, whose shaders are Sodium's
 * own with a few lines added while they are loaded. That costs no additional draws, and light comes out right under fog,
 * glass and everything else Sodium does. With both effects off Sodium's pipelines are used as they are.
 *
 * <p>If Sodium's shaders have changed so much that the lines have no place, or a driver rejects the result, the effects are
 * off. So they are while another mod has terrain drawn with a shader of its own, whose look would be lost.
 */
public final class AmbientTerrain {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final Identifier SHADER = Vibrancy.id("ambient/sodium_terrain");
    /** The same with what it takes to look up ray traced light, which only some devices can compile. */
    private static final Identifier TRACED_SHADER = Vibrancy.id("ambient/sodium_terrain_traced");

    private static final BindGroupLayout COMMON = BindGroupLayout.builder()
            .withUniform("u_Ambient", UniformType.UNIFORM_BUFFER)
            .withUniform("u_AmbientTable", UniformType.COMBINED_IMAGE_SAMPLER)
            .build();
    private static final BindGroupLayout LEVELS = textureLayout("u_AmbientLevels");
    private static final BindGroupLayout BOUNCE = textureLayout("u_AmbientBounce");
    private static final BindGroupLayout TRACED = textureLayout("u_TracedLight");

    /** One of Sodium's pipelines and what it is drawn with. */
    private record Key(RenderPipeline pipeline, boolean smooth, boolean bounce, boolean traced) {
    }

    private static final Map<Key, RenderPipeline> PIPELINES = new HashMap<>();

    private static volatile boolean isBroken;

    private AmbientTerrain() {
    }

    private static BindGroupLayout textureLayout(String name) {
        return BindGroupLayout.builder().withUniform(name, UniformType.COMBINED_IMAGE_SAMPLER).build();
    }

    public static boolean isUnavailable() {
        return isBroken || TerrainShader.owner() != null;
    }

    /** The pipeline to draw with in place of Sodium's {@code pipeline}, or null to leave it. */
    public static CompiledRenderPipeline replace(RenderPipeline pipeline, RenderPassLayout.Subpass subpass) {
        TerrainShader.follow(pipeline.getShaders().values());

        if (isUnavailable() || (!AmbientLight.isSmooth() && !AmbientLight.hasBounce())) {
            return null;
        }

        var key = new Key(pipeline, AmbientLight.isSmooth(), AmbientLight.hasBounce(), AmbientLight.isTraced());
        var compiled = RenderSystem.getCompiledPipelineNullable(PIPELINES.computeIfAbsent(key, AmbientTerrain::create), subpass);

        if (compiled == null && key.traced) {
            RayTracing.INSTANCE.fail(new IllegalStateException("the graphics driver rejected the shader for ray traced global illumination"));
            TracedIllumination.stop();
            return replace(pipeline, subpass);
        }

        if (compiled == null) {
            giveUp("terrain could not be drawn with them on " + RenderSystem.getDevice().getDeviceInfo().name());
        }

        return compiled;
    }

    /** Resource packs can replace Sodium's shaders, so what didn't work with the last ones may do now. */
    public static void retry() {
        isBroken = false;
    }

    private static void giveUp(String reason) {
        if (!isBroken) {
            isBroken = true;
            LOGGER.error("(Vibrancy) Smooth vanilla light and global illumination are not available: {}", reason);
        }
    }

    private static RenderPipeline create(Key key) {
        RenderPipeline pipeline = key.pipeline;
        ShaderDefines defines = pipeline.getShaderDefines();
        var flags = new LinkedHashSet<>(defines.flags());
        var layouts = new ArrayList<>(pipeline.getBindGroupLayouts());
        var suffix = new StringBuilder("/vibrancy_ambient");
        layouts.add(COMMON);

        if (key.smooth) {
            flags.add("SMOOTH_LIGHT");
            layouts.add(LEVELS);
            suffix.append("_smooth");
        }

        if (key.bounce) {
            flags.add("BOUNCED_LIGHT");
            layouts.add(BOUNCE);
            suffix.append("_bounce");
        }

        if (key.traced) {
            flags.add("TRACED_LIGHT");
            layouts.add(TRACED);
            suffix.append("_traced");
        }

        var shaders = new LinkedHashMap<>(pipeline.getShaders());
        shaders.replaceAll((type, shader) -> key.traced ? TRACED_SHADER : SHADER);

        return new RenderPipeline(
                pipeline.getLocation().withSuffix(suffix.toString()),
                shaders,
                new ShaderDefines(defines.values(), flags),
                layouts,
                pipeline.getColorTargetStates().toArray(ColorTargetState[]::new),
                pipeline.getDepthStencilState(),
                pipeline.getPolygonMode(),
                pipeline.isCull(),
                pipeline.getVertexFormatBindings().toArray(VertexFormat[]::new),
                pipeline.getPrimitiveTopology(),
                pipeline.pushConstantSize()
        );
    }

    public static void bind(RenderPass pass) {
        if (AmbientLight.isSmooth() || AmbientLight.hasBounce()) {
            AmbientLight.bind(pass);
        }
    }

    /**
     * Called when the game looks up a shader. {@code find} returns the source of another one, or null. So does this if the
     * shader isn't one of ours.
     */
    public static String source(Identifier id, ShaderType type, BiFunction<Identifier, ShaderType, String> find) {
        if (!id.equals(SHADER) && !id.equals(TRACED_SHADER)) {
            return null;
        }

        String source = find.apply(TerrainShader.SODIUM, type);
        String patched = type == ShaderType.VERTEX ? SodiumShaderPatch.vertex(source) : SodiumShaderPatch.fragment(source);

        if (patched == null) {
            giveUp("this version of Sodium has different shaders");
            return null;
        }

        return id.equals(TRACED_SHADER) ? SodiumShaderPatch.withAddresses(patched) : patched;
    }
}
