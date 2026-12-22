package com.thenathe.vibrancyvulkanized.rt;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.commands.RenderPassDescriptor;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFactor;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.thenathe.vibrancyvulkanized.ambient.VoxelSun;
import com.thenathe.vibrancyvulkanized.render.LightPipelines;
import com.thenathe.vibrancyvulkanized.render.PushConstants;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.typho.vibrancy.Vibrancy;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

/**
 * Sends rays from surfaces with fragment shaders that draw into textures, as the game's rendering API has no compute
 * shaders. The work of a frame is collected first and then drawn by {@link #draw}, in this order:
 *
 * <ol>
 * <li>How brightly lamps and the sun shine on a surface, and its colour. One texel for each surface.
 * <li>What it sends out when light from other surfaces is added, once for each further bounce. One texel as well. Each time
 *     has a texture of its own that is worked out from the last, so that it doesn't matter which surface is done first.
 * <li>Rays from every texel of a page, which bring back the light of the surfaces they hit.
 * <li>The pages that are drawn, which are those of 3 without the pattern of the rays.
 * </ol>
 */
public final class SurfaceTracer implements AutoCloseable {
    /** Texels along each side of a surface. The outer ones are right at its edges, so that surfaces next to each other meet. */
    static final int PAGE_SIZE = 5;
    private static final int ATLAS_SIZE = 2048;
    private static final int PAGES_PER_ROW = ATLAS_SIZE / PAGE_SIZE;
    static final int PAGES = PAGES_PER_ROW * PAGES_PER_ROW;

    /** Of the textures with one texel for each surface. */
    private static final int SINGLE_WIDTH = 512;
    private static final int SINGLE_HEIGHT = (PAGES + SINGLE_WIDTH - 1) / SINGLE_WIDTH;

    // Few at a time, as those of one pixel are sent one after the other. Many pixels at once are what graphics cards are good at
    private static final int RAYS_PER_TEXEL = 16;
    static final int GATHER_RAYS = PAGE_SIZE * PAGE_SIZE * RAYS_PER_TEXEL;
    private static final int RAYS_PER_BOUNCE_TEXEL = 2;
    private static final int BOUNCE_RAYS = PAGE_SIZE * PAGE_SIZE * RAYS_PER_BOUNCE_TEXEL;
    private static final int SUN_RAYS = 16;
    private static final int LAMP_RAYS = 4;

    private static final int JOB_INTS = 12;
    private static final int LAMP_FLOATS = 8;
    static final int NO_LAMPS = 0;

    /** Texels for each side of an entity. One with all the rays would keep the whole frame waiting for it. */
    private static final int ENTITY_SIDE_WIDTH = 4;
    /** One row for each entity, with its six sides after each other. */
    private static final int ENTITY_WIDTH = 6 * ENTITY_SIDE_WIDTH;
    public static final int MAX_ENTITIES = 256;
    private static final int RAYS_PER_ENTITY_SIDE = 64;

    private static final RenderPassLayout LIGHT_LAYOUT = RenderPassLayout.simple("Vibrancy surface light", GpuFormat.RGBA16_FLOAT, GpuFormat.RGBA8_UNORM);
    private static final RenderPassLayout FLOAT_LAYOUT = RenderPassLayout.simple("Vibrancy surfaces", GpuFormat.RGBA16_FLOAT);

    private static final ColorTargetState BLEND = new ColorTargetState(new BlendFunction(BlendFactor.ONE, BlendFactor.ONE_MINUS_SRC_ALPHA));
    private static final BindGroupLayout GATHER_TEXTURES = textures("u_TransmissionTex", "u_RadianceTex");

    private static final RenderPipeline LIGHT_PIPELINE = forSingleTexels(pipeline("light", "", textures("u_BlockTex", "u_TransmissionTex")))
            .withShaderDefine("SUN_RAYS", SUN_RAYS)
            .withShaderDefine("LAMP_RAYS", LAMP_RAYS)
            .withColorTargetState(0, ColorTargetState.DEFAULT)
            .withColorTargetState(1, ColorTargetState.DEFAULT)
            .build();
    private static final RenderPipeline BOUNCE_PIPELINE = forSingleTexels(pipeline("bounce", "", textures("u_TransmissionTex", "u_RadianceTex", "u_DirectTex", "u_AlbedoTex")))
            .withShaderDefine("BOUNCE_RAYS", RAYS_PER_BOUNCE_TEXEL)
            .withColorTargetState(ColorTargetState.DEFAULT)
            .build();
    private static final RenderPipeline GATHER_PIPELINE = gatherPipeline("/replace", ColorTargetState.DEFAULT);
    private static final RenderPipeline GATHER_MORE_PIPELINE = gatherPipeline("/blend", BLEND);
    private static final RenderPipeline ENTITY_PIPELINE = pipeline("entity", "", GATHER_TEXTURES)
            .withShaderDefine("ENTITY_WIDTH", ENTITY_WIDTH)
            .withShaderDefine("ENTITY_SIDE_WIDTH", ENTITY_SIDE_WIDTH)
            .withShaderDefine("TARGET_WIDTH", ENTITY_WIDTH)
            .withShaderDefine("TARGET_HEIGHT", MAX_ENTITIES)
            .withColorTargetState(BLEND)
            .build();
    private static final RenderPipeline FILTER_PIPELINE = filterPipeline("/replace", ColorTargetState.DEFAULT);
    private static final RenderPipeline FADE_PIPELINE = filterPipeline("/blend", BLEND);

    private static BindGroupLayout textures(String... names) {
        var builder = BindGroupLayout.builder();
        for (String name : names) {
            builder.withUniform(name, UniformType.COMBINED_IMAGE_SAMPLER);
        }
        return builder.build();
    }

    private static RenderPipeline.Builder pipeline(String name, String variant, BindGroupLayout textures) {
        return RenderPipeline.builder()
                .withLocation(Vibrancy.id("traced_surfaces/" + name + variant))
                .withVertexShader(Vibrancy.id("traced_surfaces/pages"))
                .withFragmentShader(Vibrancy.id("traced_surfaces/" + name))
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .withBindGroupLayout(textures)
                .withShaderDefine("PAGE_SIZE", PAGE_SIZE)
                .withShaderDefine("PAGES_PER_ROW", PAGES_PER_ROW)
                .withShaderDefine("SINGLE_WIDTH", SINGLE_WIDTH)
                .withCull(false)
                .withPushConstantSize(4 * PushConstants.VEC4);
    }

    private static RenderPipeline.Builder forSingleTexels(RenderPipeline.Builder builder) {
        return builder
                .withShaderDefine("SINGLE_TEXEL")
                .withShaderDefine("TARGET_WIDTH", SINGLE_WIDTH)
                .withShaderDefine("TARGET_HEIGHT", SINGLE_HEIGHT);
    }

    private static RenderPipeline.Builder forPages(RenderPipeline.Builder builder) {
        return builder
                .withShaderDefine("TARGET_WIDTH", ATLAS_SIZE)
                .withShaderDefine("TARGET_HEIGHT", ATLAS_SIZE);
    }

    private static RenderPipeline gatherPipeline(String variant, ColorTargetState target) {
        return forPages(pipeline("gather", variant, GATHER_TEXTURES))
                .withShaderDefine("RAYS_PER_TEXEL", RAYS_PER_TEXEL)
                .withShaderDefine("ROUNDS", TracedSurfaces.ROUNDS)
                .withColorTargetState(target)
                .build();
    }

    private static RenderPipeline filterPipeline(String variant, ColorTargetState target) {
        return forPages(pipeline("filter", variant, textures("u_GatheredTex")))
                .withShaderDefine("FILTER")
                .withColorTargetState(target)
                .build();
    }

    private static final class Target implements AutoCloseable {
        final GpuTexture texture;
        final GpuTextureView view;
        final long bytes;

        Target(String name, GpuFormat format, int width, int height) {
            texture = RenderSystem.getDevice().createTexture(name,
                    GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, format, width, height, 1, 1);
            view = RenderSystem.getDevice().createTextureView(texture);
            bytes = (long) width * height * format.blockSize();
            RenderSystem.getDevice().createCommandEncoder().clearColorTexture(texture, new Vector4f(0.0F));
        }

        @Override
        public void close() {
            view.close();
            texture.close();
        }
    }

    /** The {@code Job} structs of traced_pages.glsl. */
    private final class Jobs {
        final IntArrayList data = new IntArrayList();
        /** Where they are for the graphics card, only while they are drawn. */
        long address;

        int count() {
            return data.size() / JOB_INTS;
        }

        void add(SectionPos section, SectionSurfaces.Surface surface, int round, int index, long surfaces, int lamps, float weight, int rays) {
            add(section.minBlockX() - origin.getX() + (surface.cell & 15),
                    section.minBlockY() - origin.getY() + (surface.cell >> 8),
                    section.minBlockZ() - origin.getZ() + (surface.cell >> 4 & 15),
                    surface.side | surface.depth << 8 | round << 16,
                    surface.page, index, surfaces, lamps, weight, rays);
        }

        void add(int x, int y, int z, int place, int page, int index, long surfaces, int lamps, float weight, int rays) {
            data.add(x);
            data.add(y);
            data.add(z);
            data.add(place);
            data.add(page);
            data.add(index);
            data.add((int) surfaces);
            data.add((int) (surfaces >>> 32));
            data.add(lamps);
            data.add(Float.floatToRawIntBits(weight));
            data.add(rays);
            data.add(0);
        }
    }

    /** What all jobs of a frame are drawn with. */
    private record Inputs(AccelerationStructures structures, LightSources sources, long litSections, long lamps) {
    }

    private final DeviceMemory memory;
    private BlockPos origin = BlockPos.ZERO;

    private final Target gathered = new Target("Bounced light on surfaces", GpuFormat.RGBA16_FLOAT, ATLAS_SIZE, ATLAS_SIZE);
    private final Target direct = new Target("Direct light on surfaces", GpuFormat.RGBA16_FLOAT, SINGLE_WIDTH, SINGLE_HEIGHT);
    private final Target albedo = new Target("Colour of surfaces", GpuFormat.RGBA8_UNORM, SINGLE_WIDTH, SINGLE_HEIGHT);
    /** With one more bounce in each. */
    private final List<Target> radiance = new ArrayList<>();
    private final Target filtered;
    private final Target entities;
    /** All of the above. */
    private final List<Target> targets;

    private final Jobs lit = new Jobs();
    private final List<Jobs> bounced = new ArrayList<>();
    private final Jobs gatheredFirst = new Jobs();
    private final Jobs gatheredMore = new Jobs();
    private final Jobs replaced = new Jobs();
    private final Jobs faded = new Jobs();
    private final Jobs entitySides = new Jobs();
    /** All of the above, in the order in which they are drawn. */
    private final List<Jobs> jobs;
    private final FloatArrayList lampData = new FloatArrayList();

    private final RayPace pace = new RayPace();
    private final RayTimer timer;
    private int rays;

    SurfaceTracer(DeviceMemory memory) {
        this.memory = memory;
        for (int bounce = 0; bounce < TracedSurfaces.BOUNCES; bounce++) {
            radiance.add(new Target("Light from surfaces " + bounce, GpuFormat.RGBA16_FLOAT, SINGLE_WIDTH, SINGLE_HEIGHT));
            bounced.add(new Jobs());
        }
        filtered = new Target("Bounced light to draw", GpuFormat.RGBA16_FLOAT, ATLAS_SIZE, ATLAS_SIZE);
        entities = new Target("Bounced light on entities", GpuFormat.RGBA16_FLOAT, ENTITY_WIDTH, MAX_ENTITIES);
        timer = new RayTimer(pace);

        targets = new ArrayList<>(List.of(gathered, direct, albedo, filtered, entities));
        targets.addAll(radiance);
        jobs = new ArrayList<>();
        jobs.add(lit);
        jobs.addAll(bounced);
        jobs.addAll(List.of(gatheredFirst, gatheredMore, replaced, faded, entitySides));
    }

    /** What positions in the structure are relative to. Has to be set before work is asked for. */
    void setOrigin(BlockPos origin) {
        this.origin = origin;
    }

    RayPace pace() {
        return pace;
    }

    /** The light on surfaces that the terrain shader reads. */
    GpuTextureView view() {
        return filtered.view;
    }

    /** The light on entities, with a row for each and four columns for each side, in the game's order. */
    GpuTextureView entityView() {
        return entities.view;
    }

    long bytes() {
        long bytes = 0;
        for (Target target : targets) {
            bytes += target.bytes;
        }
        return bytes;
    }

    /** Returns what to pass to {@link #light}, the place of the first in the list and their number. */
    int lamps(List<TracedLamp> lamps, LightSources sources) {
        if (lamps.isEmpty() || sources.lampBrightness() <= 0) {
            return NO_LAMPS;
        }

        int first = lampData.size() / LAMP_FLOATS;
        // more than there is room for in the packed number, which would take some thousand sections in one frame
        if (first + lamps.size() > 0xFFFFFF) {
            return NO_LAMPS;
        }

        for (TracedLamp light : lamps) {
            SectionSurfaces.Lamp lamp = light.lamp();
            lampData.add(light.section().minBlockX() - origin.getX() + lamp.x());
            lampData.add(light.section().minBlockY() - origin.getY() + lamp.y());
            lampData.add(light.section().minBlockZ() - origin.getZ() + lamp.z());
            lampData.add(lamp.radius());
            lampData.add(lamp.red() * sources.lampBrightness());
            lampData.add(lamp.green() * sources.lampBrightness());
            lampData.add(lamp.blue() * sources.lampBrightness());
            lampData.add(0.0F);
        }
        return first << 8 | lamps.size();
    }

    private int count(int rays) {
        this.rays += rays;
        return rays;
    }

    /** Asks for the light that lamps and the sun shine on a surface. Returns the number of rays. */
    int light(SectionPos section, SectionSurfaces.Surface surface, int index, long surfaces, int lamps) {
        if (surface.page == SectionSurfaces.NO_PAGE) {
            return 0;
        }
        lit.add(section, surface, 0, index, surfaces, lamps, 1, SUN_RAYS);
        return count((lamps & 0xFF) * LAMP_RAYS + (surface.sky > 0 ? SUN_RAYS : 0));
    }

    /** Asks for the light that a surface sends out if the light of others gets to it a {@code bounce}-th time, from 0. */
    int bounce(SectionPos section, SectionSurfaces.Surface surface, int bounce) {
        if (surface.page == SectionSurfaces.NO_PAGE) {
            return 0;
        }
        bounced.get(bounce).add(section, surface, 0, 0, 0L, 0, 1, RAYS_PER_BOUNCE_TEXEL);
        return count(BOUNCE_RAYS);
    }

    /** Asks for the light that a surface gets from others. In the end all rounds count the same. */
    int gather(SectionPos section, SectionSurfaces.Surface surface, int round) {
        if (surface.page == SectionSurfaces.NO_PAGE) {
            return 0;
        }
        Jobs jobs = round == 0 ? gatheredFirst : gatheredMore;
        jobs.add(section, surface, round, 0, 0L, 0, 1.0F / (round + 1), RAYS_PER_TEXEL);
        return count(GATHER_RAYS);
    }

    /** Asks for a page to be drawn from now on the way it is, or a mixture of that and how it was drawn before. */
    void filter(SectionPos section, SectionSurfaces.Surface surface, float weight) {
        if (surface.page != SectionSurfaces.NO_PAGE) {
            Jobs jobs = weight < 1 ? faded : replaced;
            jobs.add(section, surface, 0, 0, 0L, 0, weight, 1);
        }
    }

    /** Removes the light that a page has from another surface, so that it is neither drawn nor found by rays. */
    void empty(SectionPos section, SectionSurfaces.Surface surface) {
        if (surface.page != SectionSurfaces.NO_PAGE) {
            lit.add(section, surface, 0, 0, 0L, 0, 1, 0);
            for (Jobs jobs : bounced) {
                jobs.add(section, surface, 0, 0, 0L, 0, 1, 0);
            }
            replaced.add(section, surface, 0, 0, 0L, 0, 1, 0);
        }
    }

    /** Asks for the light around a point, which counts {@code weight} next to what is in the {@code row} already. */
    public void lightEntity(double x, double y, double z, int row, float weight) {
        int blockX = Mth.floor(x);
        int blockY = Mth.floor(y);
        int blockZ = Mth.floor(z);
        int rest = (int) ((x - blockX) * 1024) | (int) ((y - blockY) * 1024) << 10 | (int) ((z - blockZ) * 1024) << 20;
        for (int side = 0; side < 6; side++) {
            entitySides.add(blockX - origin.getX(), blockY - origin.getY(), blockZ - origin.getZ(), side,
                    row * ENTITY_WIDTH + side * ENTITY_SIDE_WIDTH, rest, 0L, 0, weight, RAYS_PER_ENTITY_SIDE);
        }
    }

    /** Draws all that was asked for since the last time. {@code litSections} is the address of the table that finds surfaces. */
    void draw(AccelerationStructures structures, LightSources sources, long litSections) {
        int total = 0;
        for (Jobs list : jobs) {
            total += list.count();
        }
        if (total == 0) {
            lampData.clear();
            return;
        }

        DeviceMemory.Buffer jobBuffer = memory.upload((long) total * JOB_INTS * Integer.BYTES, DeviceMemory.STORAGE);
        DeviceMemory.Buffer lampBuffer = memory.upload((long) Math.max(lampData.size(), LAMP_FLOATS) * Float.BYTES, DeviceMemory.STORAGE);
        long offset = 0;
        for (Jobs list : jobs) {
            list.address = jobBuffer.address + offset;
            MemoryUtil.memIntBuffer(jobBuffer.mapped + offset, list.data.size()).put(list.data.elements(), 0, list.data.size());
            offset += (long) list.data.size() * Integer.BYTES;
        }
        MemoryUtil.memFloatBuffer(lampBuffer.mapped, lampData.size()).put(lampData.elements(), 0, lampData.size());
        Inputs inputs = new Inputs(structures, sources, litSections, lampBuffer.address);

        timer.start();

        if (lit.count() > 0) {
            try (RenderPass pass = beginPass("Light on surfaces", LIGHT_LAYOUT, direct, albedo)) {
                pass.setUniform("u_BlockTex", blockAtlas(), nearest());
                pass.setUniform("u_TransmissionTex", transmission(), nearest());
                draw(pass, LIGHT_PIPELINE, lit, inputs);
            }
        }

        for (int bounce = 0; bounce < bounced.size(); bounce++) {
            if (bounced.get(bounce).count() > 0) {
                try (RenderPass pass = beginPass("Light from surfaces", FLOAT_LAYOUT, radiance.get(bounce))) {
                    pass.setUniform("u_TransmissionTex", transmission(), nearest());
                    pass.setUniform("u_RadianceTex", (bounce == 0 ? direct : radiance.get(bounce - 1)).view, nearest());
                    pass.setUniform("u_DirectTex", direct.view, nearest());
                    pass.setUniform("u_AlbedoTex", albedo.view, nearest());
                    draw(pass, BOUNCE_PIPELINE, bounced.get(bounce), inputs);
                }
            }
        }

        if (gatheredFirst.count() + gatheredMore.count() > 0) {
            try (RenderPass pass = beginPass("Bounced light", FLOAT_LAYOUT, gathered)) {
                pass.setUniform("u_TransmissionTex", transmission(), nearest());
                pass.setUniform("u_RadianceTex", radiance.getLast().view, nearest());
                draw(pass, GATHER_PIPELINE, gatheredFirst, inputs);
                draw(pass, GATHER_MORE_PIPELINE, gatheredMore, inputs);
            }
        }

        // while the structure is empty there is nothing to get light from either
        if (entitySides.count() > 0 && structures.sceneAddress() != 0) {
            try (RenderPass pass = beginPass("Bounced light on entities", FLOAT_LAYOUT, entities)) {
                pass.setUniform("u_TransmissionTex", transmission(), nearest());
                pass.setUniform("u_RadianceTex", radiance.getLast().view, nearest());
                draw(pass, ENTITY_PIPELINE, entitySides, inputs);
            }
        }

        if (replaced.count() + faded.count() > 0) {
            try (RenderPass pass = beginPass("Bounced light to draw", FLOAT_LAYOUT, filtered)) {
                pass.setUniform("u_GatheredTex", gathered.view, nearest());
                draw(pass, FILTER_PIPELINE, replaced, inputs);
                draw(pass, FADE_PIPELINE, faded, inputs);
            }
        }

        timer.stop(rays);
        rays = 0;
        jobBuffer.release();
        lampBuffer.release();
        for (Jobs list : jobs) {
            list.data.clear();
        }
        lampData.clear();
    }

    private void draw(RenderPass pass, RenderPipeline pipeline, Jobs jobs, Inputs inputs) {
        if (jobs.count() == 0) {
            return;
        }
        if (!LightPipelines.INSTANCE.use(pass, pipeline)) {
            throw new IllegalStateException("the graphics driver rejected the shader " + pipeline.getLocation());
        }

        VoxelSun sun = inputs.sources.sun();
        PushConstants constants = PushConstants.INSTANCE.begin();
        if (jobs == replaced || jobs == faded) {
            constants.longs(inputs.litSections, 0L)
                    .longs(jobs.address, 0L)
                    .vec4(tableOrigin(origin.getX()), tableOrigin(origin.getY()), tableOrigin(origin.getZ()), 0);
        } else {
            constants.longs(inputs.structures.sceneAddress(), inputs.structures.sectionTableAddress())
                    .longs(jobs.address, inputs.lamps)
                    .vec4(sun == null ? 0 : sun.getX(), sun == null ? 1 : sun.getY(), sun == null ? 0 : sun.getZ(), 0);
        }
        constants.vec4(sun == null ? 0 : sun.getRed(), sun == null ? 0 : sun.getGreen(), sun == null ? 0 : sun.getBlue(), inputs.sources.glowBrightness())
                .push(pass);
        pass.draw(jobs.count() * 6, 1, 0, 0);
    }

    /** The place of a block in the table of sections, moved up so that everything around it is positive as well. */
    private static float tableOrigin(int block) {
        return Math.floorMod(block, TracedSurfaces.TABLE_PERIOD) + TracedSurfaces.TABLE_PERIOD;
    }

    private static GpuSampler nearest() {
        return RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
    }

    @SuppressWarnings("deprecation")
    private static GpuTextureView blockAtlas() {
        return Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView();
    }

    private static GpuTextureView transmission() {
        return Minecraft.getInstance().getTextureManager().getTexture(Vibrancy.transmissionAtlasLocation).textureView();
    }

    private static RenderPass beginPass(String name, RenderPassLayout layout, Target... targets) {
        var descriptor = RenderPassDescriptor.builder(() -> name, layout);
        for (Target target : targets) {
            descriptor.withAttachment(target.view);
        }
        return RenderSystem.getDevice().createCommandEncoder().createRenderPass(descriptor.build());
    }

    @Override
    public void close() {
        timer.close();
        for (Target target : targets) {
            target.close();
        }
    }
}
