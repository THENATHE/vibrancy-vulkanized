package com.thenathe.vibrancyvulkanized.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import kotlin.Unit;
import net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataStorage;
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataUnsafe;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.minecraft.client.Minecraft;
import net.typho.vibrancy.Vibrancy;
import net.typho.vibrancy.storage.RaytracedLight;
import net.typho.vibrancy.util.ShadowMap;
import org.jspecify.annotations.Nullable;

/**
 * Renders the terrain around every light into six 90 degree views. Each light has a map of solid blocks, and one of
 * translucent blocks with their colour if there are any.
 */
public final class ShadowMapProvider implements LightShadowProvider {
    // 1 is taken by entity shadows
    private static final int FLAG_TRANSLUCENT = 2;
    /** How far from the camera, in blocks, animated textures are kept up to date. */
    private static final int ANIMATION_DISTANCE = 32;

    private static final List<TerrainRenderPass> TRANSLUCENT_PASSES = List.of(DefaultTerrainRenderPasses.TRANSLUCENT);

    private static final class Maps {
        @Nullable ShadowMap solid;
        @Nullable ShadowMap translucent;
        boolean solidDirty = true;
        boolean translucentDirty = true;
        long lastAnimated = Long.MIN_VALUE;

        boolean isDirty() {
            return solidDirty || translucentDirty;
        }
    }

    private record FaceDraws(RenderRegion region, int face, DrawList list) {
    }

    private final Map<RaytracedLight, Maps> mapsByLight = new IdentityHashMap<>();
    private final ShadowMap.Pool solidPool = new ShadowMap.Pool(CubeShadowProjection.MAP_WIDTH, CubeShadowProjection.FACE_SIZE, false, "Light shadow map");
    private final ShadowMap.Pool translucentPool = new ShadowMap.Pool(CubeShadowProjection.MAP_WIDTH, CubeShadowProjection.FACE_SIZE, true, "Light tint map");
    private final BindGroupLayout bindGroupLayout = BindGroupLayout.builder()
            .withUniform("u_ShadowTex", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("u_TranslucentColorTex", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("u_TranslucentDepthTex", UniformType.COMBINED_IMAGE_SAMPLER)
            .build();

    private boolean ignoreBudget;
    private int updatedMaps;

    public int getUpdatedMaps() {
        return updatedMaps;
    }

    @Override
    public String getShaderDefine() {
        return "SHADOW_MAPS";
    }

    @Override
    public BindGroupLayout getBindGroupLayout() {
        return bindGroupLayout;
    }

    @Override
    public @Nullable String unavailableReason() {
        return null;
    }

    @Override
    public void update(List<RaytracedLight> lights, List<RaytracedLight> visible, LightFrame frame) {
        ShadowMap.getEmpty(); // has to exist before the render pass that binds it
        updatedMaps = 0;

        int kept = Math.min(lights.size(), VibrancySettings.maxRaytracedLights * 2);

        for (int index = kept; index < lights.size(); index++) {
            release(lights.get(index));
        }

        // the visible ones first, the rest gets what is left so that turning around doesn't show unlit places
        int budget = VibrancySettings.shadowMapUpdatesPerFrame;

        if (ignoreBudget) {
            budget = Math.max(visible.size(), budget);
            ignoreBudget = false;
        }

        int left = updateDirty(visible, visible.size(), budget);
        updateDirty(lights, kept, left);
        updateAnimated(visible, frame);
    }

    /** Goes through the first {@code count} lights and returns what is left of the {@code budget}. */
    private int updateDirty(List<RaytracedLight> lights, int count, int budget) {
        int left = budget;

        for (int index = 0; index < count && left > 0; index++) {
            RaytracedLight light = lights.get(index);
            Maps maps = mapsByLight.get(light);

            if (maps == null) {
                maps = new Maps();
                mapsByLight.put(light, maps);
            }

            if (maps.isDirty()) {
                updateStatic(light, maps);
                left--;
            }
        }

        return left;
    }

    private void updateAnimated(List<RaytracedLight> visible, LightFrame frame) {
        int budget = VibrancySettings.animatedShadowMapUpdatesPerFrame;

        for (RaytracedLight light : visible) {
            if (budget <= 0 || light.distanceSquared > ANIMATION_DISTANCE * ANIMATION_DISTANCE) {
                break;
            }

            Maps maps = mapsByLight.get(light);

            if (maps == null || light.getAnimatedTextures().isEmpty() || maps.solid == null || maps.isDirty() || maps.lastAnimated == frame.gameTime) {
                continue;
            }

            maps.lastAnimated = frame.gameTime;
            maps.solidDirty = light.getAnimatedCutout();
            maps.translucentDirty = true;
            updateStatic(light, maps);
            budget--;
        }
    }

    private void updateStatic(RaytracedLight light, Maps maps) {
        if (maps.solidDirty) {
            List<FaceDraws> draws = collectDraws(light, Vibrancy.solidPasses, true);

            if (maps.solid == null) {
                maps.solid = solidPool.acquire();
            }

            draw(light, maps.solid, draws, "solid");
            maps.solidDirty = false;
        }

        if (maps.translucentDirty) {
            List<FaceDraws> draws = collectDraws(light, TRANSLUCENT_PASSES, false);

            if (draws.isEmpty()) {
                if (maps.translucent != null) {
                    translucentPool.release(maps.translucent);
                    maps.translucent = null;
                }
            } else {
                if (maps.translucent == null) {
                    maps.translucent = translucentPool.acquire();
                }

                draw(light, maps.translucent, draws, "translucent");
            }

            maps.translucentDirty = false;
        }

        light.numUpdates++;
        updatedMaps++;
    }

    /** What each of the six views can see. */
    private static List<FaceDraws> collectDraws(RaytracedLight light, List<TerrainRenderPass> passes, boolean cullFacings) {
        List<FaceDraws> draws = new ArrayList<>();

        for (Map.Entry<RenderRegion, List<RenderSection>> entry : light.getSections().entrySet()) {
            RenderRegion region = entry.getKey();

            for (int face = 0; face < CubeShadowProjection.FACES; face++) {
                for (TerrainRenderPass pass : passes) {
                    SectionRenderDataStorage storage = region.getStorage(pass);

                    if (storage == null) {
                        continue;
                    }

                    for (RenderSection section : entry.getValue()) {
                        long pMeshData = storage.getDataPointer(section.getSectionIndex());
                        int mask = SectionRenderDataUnsafe.getSliceMask(pMeshData);

                        if (cullFacings) {
                            mask &= DefaultChunkRenderer.getVisibleFaces(
                                    light.pos.getX(), light.pos.getY(), light.pos.getZ(), section.getChunkX(), section.getChunkY(), section.getChunkZ());
                        }

                        if (mask != 0 && isInFace(light, section, face)) {
                            DrawList.Builder.add(pMeshData, mask);
                        }
                    }
                }

                DrawList list = DrawList.Builder.build();

                if (list != null) {
                    draws.add(new FaceDraws(region, face, list));
                }
            }
        }

        return draws;
    }

    /** With one block of slack for models that reach out of their section. */
    private static boolean isInFace(RaytracedLight light, RenderSection section, int face) {
        return CubeShadowProjection.isInFace(
                face,
                section.getOriginX() - 1 - light.x,
                section.getOriginY() - 1 - light.y,
                section.getOriginZ() - 1 - light.z,
                section.getOriginX() + 17 - light.x,
                section.getOriginY() + 17 - light.y,
                section.getOriginZ() + 17 - light.z);
    }

    private static void draw(RaytracedLight light, ShadowMap map, List<FaceDraws> draws, String type) {
        QuadIndices.upload();

        map.update(() -> "Update light " + type + " shadow map", pass -> {
            drawFaces(pass, light, map.hasColor, draws);
            return Unit.INSTANCE;
        });

        for (FaceDraws draw : draws) {
            draw.list.close();
        }
    }

    private static void drawFaces(RenderPass pass, RaytracedLight light, boolean hasColor, List<FaceDraws> draws) {
        if (!LightPipelines.use(pass, LightPipelines.blockLightShadowMap(hasColor, null))) {
            return;
        }

        pass.setUniform(
                "u_BlockTex",
                Minecraft.getInstance().getTextureManager().getTexture(Vibrancy.transmissionAtlasLocation).textureView(),
                RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
        QuadIndices.bind(pass);

        for (FaceDraws draw : draws) {
            RenderRegion region = draw.region;
            RenderRegion.DeviceResources resources = region.getResources();

            if (resources == null) {
                continue;
            }

            pass.setViewport(draw.face * CubeShadowProjection.FACE_SIZE, 0, CubeShadowProjection.FACE_SIZE, CubeShadowProjection.FACE_SIZE);
            PushConstants.begin()
                    .vec4(
                            (float) (region.getOriginX() - light.x),
                            (float) (region.getOriginY() - light.y),
                            (float) (region.getOriginZ() - light.z),
                            light.info.radius)
                    .vec4(draw.face, 0.0F, 0.0F, 0.0F)
                    .push(pass);
            pass.setVertexBuffer(0, resources.getGeometryBuffer().slice());
            draw.list.draw(pass);
        }
    }

    @Override
    public boolean isReady(RaytracedLight light) {
        return getSolidMap(light) != null;
    }

    /** For the debug screen. */
    public @Nullable ShadowMap getSolidMap(RaytracedLight light) {
        Maps maps = mapsByLight.get(light);
        return maps == null ? null : maps.solid;
    }

    public @Nullable ShadowMap getTranslucentMap(RaytracedLight light) {
        Maps maps = mapsByLight.get(light);
        return maps == null ? null : maps.translucent;
    }

    public boolean isDirty(RaytracedLight light) {
        Maps maps = mapsByLight.get(light);
        return maps == null || maps.isDirty();
    }

    @Override
    public int bind(RenderPass pass, RaytracedLight light) {
        GpuSampler sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        pass.setUniform("u_TranslucentColorTex", orEmpty(getTranslucentMap(light)).getColor(), sampler);
        return bindDepths(pass, light);
    }

    /** What is needed to find out where shadows are, without their colour. The light doesn't have to be ready. */
    public int bindDepths(RenderPass pass, RaytracedLight light) {
        ShadowMap translucent = getTranslucentMap(light);
        GpuSampler sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);

        pass.setUniform("u_ShadowTex", orEmpty(getSolidMap(light)).getDepth(), sampler);
        pass.setUniform("u_TranslucentDepthTex", orEmpty(translucent).getDepth(), sampler);

        return translucent != null ? FLAG_TRANSLUCENT : 0;
    }

    private static ShadowMap orEmpty(@Nullable ShadowMap map) {
        return map == null ? ShadowMap.getEmpty() : map;
    }

    @Override
    public void invalidate(RaytracedLight light) {
        Maps maps = mapsByLight.get(light);

        if (maps != null) {
            maps.solidDirty = true;
            maps.translucentDirty = true;
        }
    }

    /** Draws the maps of all visible lights in the next update, for when they were lit another way until now. */
    public void catchUp() {
        ignoreBudget = true;
    }

    /** Frees the maps of all other lights. */
    public void retain(Collection<RaytracedLight> lights) {
        if (mapsByLight.isEmpty()) {
            return;
        }

        Set<RaytracedLight> kept = Collections.newSetFromMap(new IdentityHashMap<>());
        kept.addAll(lights);

        for (RaytracedLight light : List.copyOf(mapsByLight.keySet())) {
            if (!kept.contains(light)) {
                release(light);
            }
        }
    }

    @Override
    public void release(RaytracedLight light) {
        Maps maps = mapsByLight.remove(light);

        if (maps == null) {
            return;
        }

        if (maps.solid != null) {
            solidPool.release(maps.solid);
        }

        if (maps.translucent != null) {
            translucentPool.release(maps.translucent);
        }
    }

    @Override
    public void close() {
        List.copyOf(mapsByLight.keySet()).forEach(this::release);
        solidPool.close();
        translucentPool.close();
    }
}
