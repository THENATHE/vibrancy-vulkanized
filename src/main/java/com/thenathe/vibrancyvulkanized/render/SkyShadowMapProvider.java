package com.thenathe.vibrancyvulkanized.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import kotlin.Unit;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataStorage;
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataUnsafe;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import net.typho.vibrancy.Vibrancy;
import net.typho.vibrancy.ext.RenderRegionExt;
import net.typho.vibrancy.mixin.collection.RenderRegionAccessor;
import net.typho.vibrancy.util.ShadowMap;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;

/**
 * One map around the camera that gets coarser with distance. Terrain is only drawn again when the light turned, the camera
 * left the block the map is centred on, or terrain changed; entities are in a map of their own.
 */
public final class SkyShadowMapProvider implements SkyShadowProvider {
    private static final int FLAG_DYNAMIC = 1;
    private static final int FLAG_TRANSLUCENT = 2;
    private static final int FLAG_DYNAMIC_TINT = 4;
    /** The map's centre moves in steps of this many blocks. */
    private static final int CENTER_STEP = 2;

    /** At least how often changes to terrain show while the game's time stands still. */
    private static final long REDRAW_NANOSECONDS = 50_000_000L;

    private static final List<TerrainRenderPass> TRANSLUCENT_PASSES = List.of(DefaultTerrainRenderPasses.TRANSLUCENT);

    private record RegionDraws(int version, @Nullable DrawList solid, @Nullable DrawList translucent) {
        void close() {
            if (solid != null) {
                solid.close();
            }

            if (translucent != null) {
                translucent.close();
            }
        }
    }

    private final Map<RenderRegion, RegionDraws> drawsByRegion = new IdentityHashMap<>();
    private final BindGroupLayout bindGroupLayout = BindGroupLayout.builder()
            .withUniform("u_ShadowTex", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("u_DynamicShadowTex", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("u_DynamicTintTex", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("u_DynamicTintDepthTex", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("u_TranslucentColorTex", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("u_TranslucentDepthTex", UniformType.COMBINED_IMAGE_SAMPLER)
            .build();

    private @Nullable ShadowMap solid;
    private @Nullable ShadowMap translucent;
    private @Nullable ShadowMap dynamic;
    /** For slimes and other translucent models, created when there is one. */
    private @Nullable ShadowMap dynamicTint;
    private boolean hasTranslucent;
    private boolean hasDynamic;
    private boolean hasDynamicTint;

    private final Matrix4f shadowMatrix = new Matrix4f();
    private final Matrix4f drawnMatrix = new Matrix4f().zero();
    private int centerX;
    private int centerY;
    private int centerZ;
    private long drawnTick = Long.MIN_VALUE;
    private long drawnNanoseconds;
    private int updates;

    public int getUpdates() {
        return updates;
    }

    /** For the debug screen. */
    public @Nullable ShadowMap getSolidMap() {
        return solid;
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
    public Matrix4fc getShadowMatrix() {
        return shadowMatrix;
    }

    @Override
    public @Nullable String unavailableReason() {
        return null;
    }

    @Override
    public void update(Matrix4fc skyMatrix, LightFrame frame) {
        ShadowMap.getEmpty(); // has to exist before the render pass that binds it

        int newX = Math.floorDiv(frame.camera.intX, CENTER_STEP) * CENTER_STEP;
        int newY = Math.floorDiv(frame.camera.intY, CENTER_STEP) * CENTER_STEP;
        int newZ = Math.floorDiv(frame.camera.intZ, CENTER_STEP) * CENTER_STEP;
        boolean moved = newX != centerX || newY != centerY || newZ != centerZ || !skyMatrix.equals(drawnMatrix);
        boolean resized = resize();
        long now = System.nanoTime();
        boolean isDue = drawnTick != frame.gameTime || now - drawnNanoseconds > REDRAW_NANOSECONDS;

        // chunks loading in change terrain almost every frame, once per tick is enough for those
        if (moved || resized || (isDue && hasTerrainChanged())) {
            centerX = newX;
            centerY = newY;
            centerZ = newZ;
            drawnMatrix.set(skyMatrix);
            drawnTick = frame.gameTime;
            drawnNanoseconds = now;
            drawTerrain();
            updates++;
        }

        shadowMatrix.set(drawnMatrix).translate(frame.camera.intX - centerX, frame.camera.intY - centerY, frame.camera.intZ - centerZ);
        drawEntities(frame);
    }

    /** Returns whether the maps were created or replaced. */
    private boolean resize() {
        int largest = RenderSystem.getDevice().getDeviceInfo().limits().maxTextureSizeForFormat(GpuFormat.D32_FLOAT);
        int size = Math.clamp(VibrancySettings.skyLightResolution, 512, largest);

        if (solid != null && solid.width == size && (translucent != null) == VibrancySettings.skyLightTranslucentEnabled) {
            return false;
        }

        closeMaps();
        solid = new ShadowMap(size, size, false, "Sky light shadow map");
        dynamic = new ShadowMap(size / 2, size / 2, false, "Sky light entity shadow map");

        if (VibrancySettings.skyLightTranslucentEnabled) {
            translucent = new ShadowMap(size / 2, size / 2, true, "Sky light tint map");
        }

        return true;
    }

    private static Collection<RenderRegion> loadedRegions() {
        RenderSectionManager sectionManager = Vibrancy.INSTANCE.getSectionManager();
        return sectionManager == null ? List.of() : sectionManager.regions.getLoadedRegions();
    }

    private boolean isUpToDate(RenderRegion region) {
        RegionDraws draws = drawsByRegion.get(region);
        return draws != null && draws.version == ((RenderRegionExt) region).vibrancy$getGeometryVersion();
    }

    private boolean hasTerrainChanged() {
        Collection<RenderRegion> regions = loadedRegions();

        if (regions.size() != drawsByRegion.size()) {
            return true;
        }

        for (RenderRegion region : regions) {
            if (!isUpToDate(region)) {
                return true;
            }
        }

        return false;
    }

    private void drawTerrain() {
        Collection<RenderRegion> regions = loadedRegions();
        Set<RenderRegion> loaded = Collections.newSetFromMap(new IdentityHashMap<>());
        loaded.addAll(regions);

        drawsByRegion.entrySet().removeIf(entry -> {
            if (loaded.contains(entry.getKey())) {
                return false;
            }

            entry.getValue().close();
            return true;
        });

        for (RenderRegion region : regions) {
            if (isUpToDate(region)) {
                continue;
            }

            RegionDraws old = drawsByRegion.get(region);

            if (old != null) {
                old.close();
            }

            int version = ((RenderRegionExt) region).vibrancy$getGeometryVersion();
            drawsByRegion.put(region, new RegionDraws(version, collectDraws(region, Vibrancy.solidPasses), collectDraws(region, TRANSLUCENT_PASSES)));
        }

        QuadIndices.upload();
        drawTerrain(solid, false);
        hasTranslucent = translucent != null && hasTranslucentDraws();

        if (hasTranslucent) {
            drawTerrain(translucent, true);
        }
    }

    private boolean hasTranslucentDraws() {
        for (RegionDraws draws : drawsByRegion.values()) {
            if (draws.translucent != null) {
                return true;
            }
        }

        return false;
    }

    private static @Nullable DrawList collectDraws(RenderRegion region, List<TerrainRenderPass> passes) {
        for (TerrainRenderPass pass : passes) {
            SectionRenderDataStorage storage = region.getStorage(pass);

            if (storage == null) {
                continue;
            }

            for (RenderSection section : ((RenderRegionAccessor) region).vibrancy$sections()) {
                if (section == null) {
                    continue;
                }

                long pMeshData = storage.getDataPointer(section.getSectionIndex());
                int mask = SectionRenderDataUnsafe.getSliceMask(pMeshData);

                if (mask != 0) {
                    DrawList.Builder.add(pMeshData, mask);
                }
            }
        }

        return DrawList.Builder.build();
    }

    private void drawTerrain(ShadowMap map, boolean isTranslucent) {
        map.update(() -> "Update sky light " + (isTranslucent ? "translucent" : "solid") + " shadow map", pass -> {
            drawRegions(pass, map.hasColor, isTranslucent);
            return Unit.INSTANCE;
        });
    }

    private void drawRegions(RenderPass pass, boolean hasColor, boolean isTranslucent) {
        if (!LightPipelines.use(pass, LightPipelines.skyLightShadowMap(hasColor, null))) {
            return;
        }

        pass.setUniform(
                "u_BlockTex",
                Minecraft.getInstance().getTextureManager().getTexture(Vibrancy.transmissionAtlasLocation).textureView(),
                RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
        QuadIndices.bind(pass);

        for (Map.Entry<RenderRegion, RegionDraws> entry : drawsByRegion.entrySet()) {
            RenderRegion region = entry.getKey();
            DrawList draws = isTranslucent ? entry.getValue().translucent : entry.getValue().solid;
            RenderRegion.DeviceResources resources = region.getResources();

            if (draws == null || resources == null) {
                continue;
            }

            PushConstants.begin()
                    .mat4(drawnMatrix)
                    .vec4(region.getOriginX() - centerX, region.getOriginY() - centerY, region.getOriginZ() - centerZ, 0.0F)
                    .push(pass);
            pass.setVertexBuffer(0, resources.getGeometryBuffer().slice());
            draws.draw(pass);
        }
    }

    private static boolean isNear(EntityGeometry.Entry entry, Vec3 camera, double distance) {
        return entry.hasDraws() && entry.bounds.distanceToSqr(camera) <= distance * distance;
    }

    private void drawEntities(LightFrame frame) {
        double distance = VibrancySettings.skyLightEntityShadowDistance;
        Vec3 camera = new Vec3(frame.camera.x, frame.camera.y, frame.camera.z);

        hasDynamic = false;
        hasDynamicTint = false;

        for (EntityGeometry.Entry entry : EntityGeometry.getEntries()) {
            if (isNear(entry, camera, distance)) {
                hasDynamic = true;
                hasDynamicTint = hasDynamicTint || (translucent != null && entry.castsTint());
            }
        }

        if (!hasDynamic) {
            return;
        }

        Matrix4f matrix = drawnMatrix.translate(
                (float) (frame.camera.x - centerX),
                (float) (frame.camera.y - centerY),
                (float) (frame.camera.z - centerZ),
                new Matrix4f());

        drawEntities(dynamic, matrix, camera, distance);

        if (hasDynamicTint) {
            if (dynamicTint == null) {
                dynamicTint = new ShadowMap(solid.width / 4, solid.height / 4, true, "Sky light entity tint map");
            }

            drawEntities(dynamicTint, matrix, camera, distance);
        }
    }

    private void drawEntities(ShadowMap map, Matrix4f matrix, Vec3 camera, double distance) {
        boolean isTint = map.hasColor;

        map.update(() -> isTint ? "Update sky light entity tint map" : "Update sky light entity shadow map", pass -> {
            drawBatches(pass, isTint, matrix, camera, distance);
            return Unit.INSTANCE;
        });
    }

    private void drawBatches(RenderPass pass, boolean isTint, Matrix4f matrix, Vec3 camera, double distance) {
        VertexFormat format = null;
        boolean isUsable = false;

        for (EntityBatch batch : EntityGeometry.getBatches()) {
            if (isTint && !batch.key.castsTint()) {
                continue;
            }

            if (batch.key.format() != format) {
                format = batch.key.format();
                isUsable = EntityGeometry.usePipeline(pass, LightPipelines.skyLightShadowMap(isTint, format));
            }

            if (!isUsable) {
                continue;
            }

            for (int part = 0; part < batch.size(); part++) {
                if (isNear(batch.entry(part), camera, distance)) {
                    batch.collect(part);
                }
            }

            if (!QuadDraws.isEmpty()) {
                PushConstants.begin()
                        .mat4(matrix)
                        .vec4(0.0F, 0.0F, 0.0F, isTint || !hasDynamicTint ? EntityGeometry.CUTOUT : batch.getShadowCutoff())
                        .push(pass);
                batch.bindTexture(pass);
                QuadDraws.draw(pass);
            }
        }
    }

    @Override
    public int bind(RenderPass pass) {
        GpuSampler sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        ShadowMap tint = hasTranslucent && translucent != null ? translucent : ShadowMap.getEmpty();
        ShadowMap entities = hasDynamic && dynamic != null ? dynamic : ShadowMap.getEmpty();
        ShadowMap entityTint = hasDynamicTint && dynamicTint != null ? dynamicTint : ShadowMap.getEmpty();

        pass.setUniform("u_ShadowTex", solid.getDepth(), sampler);
        pass.setUniform("u_DynamicShadowTex", entities.getDepth(), sampler);
        pass.setUniform("u_DynamicTintTex", entityTint.getColor(), sampler);
        pass.setUniform("u_DynamicTintDepthTex", entityTint.getDepth(), sampler);
        pass.setUniform("u_TranslucentColorTex", tint.getColor(), sampler);
        pass.setUniform("u_TranslucentDepthTex", tint.getDepth(), sampler);

        return (hasDynamic ? FLAG_DYNAMIC : 0)
                | (hasTranslucent ? FLAG_TRANSLUCENT : 0)
                | (hasDynamicTint ? FLAG_DYNAMIC_TINT : 0);
    }

    private void closeMaps() {
        close(solid);
        close(translucent);
        close(dynamic);
        close(dynamicTint);
        solid = null;
        translucent = null;
        dynamic = null;
        dynamicTint = null;
    }

    private static void close(@Nullable ShadowMap map) {
        if (map != null) {
            map.close();
        }
    }

    @Override
    public void close() {
        closeMaps();
        drawsByRegion.values().forEach(RegionDraws::close);
        drawsByRegion.clear();
    }
}
