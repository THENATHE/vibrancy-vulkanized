package com.thenathe.vibrancyvulkanized.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.rt.RayBudget;
import com.thenathe.vibrancyvulkanized.rt.RayTracing;
import com.thenathe.vibrancyvulkanized.surface.SurfaceShading;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import kotlin.Unit;
import net.caffeinemc.mods.sodium.api.texture.SpriteUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.world.phys.AABB;
import net.typho.vibrancy.Vibrancy;
import net.typho.vibrancy.storage.BlockLightStorage;
import net.typho.vibrancy.storage.RaytracedLight;
import net.typho.vibrancy.util.ShadowMap;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

/** Draws raytraced lights from all regions, nearest first. */
public final class BlockLightRenderer {
    /** Lights whose surroundings are looked up again per frame. */
    private static final int COLLECTS_PER_FRAME = 64;

    private static final Comparator<RaytracedLight> BY_DISTANCE = Comparator.comparingDouble(light -> light.distanceSquared);

    /** Always there. Lights that {@link #shadows} isn't ready for use these. */
    private static final ShadowMapProvider shadowMaps = new ShadowMapProvider();
    private static LightShadowProvider shadows = shadowMaps;

    private static long frameCount;
    private static long lastFrameTime;
    private static float frameSeconds;

    // only filled during prepare, and kept because a world can have thousands of lights
    private static final List<RaytracedLight> lights = new ArrayList<>();
    private static final List<RaytracedLight> onScreen = new ArrayList<>();

    private static final List<RaytracedLight> visible = new ArrayList<>();

    /** The vertices that are bound while terrain is lit, lights near each other are mostly in the same region. */
    private static @Nullable GpuBuffer boundGeometry;

    private static int total;
    private static int collected;
    private static int rendered;

    private static @Nullable ShadowMap noMaterialMap;

    private BlockLightRenderer() {
    }

    public static ShadowMapProvider getShadowMaps() {
        return shadowMaps;
    }

    /** Where terrain shadows come from: {@link #getShadowMaps}, or ray tracing while that is turned on and works. */
    public static LightShadowProvider getShadows() {
        return shadows;
    }

    /** The lights on screen that are drawn, sorted by distance. The same list every frame, with other contents. */
    public static List<RaytracedLight> getVisible() {
        return visible;
    }

    public static int getTotal() {
        return total;
    }

    public static int getCollected() {
        return collected;
    }

    public static int getRendered() {
        return rendered;
    }

    /** Black, for models without a material texture. */
    public static GpuTextureView getNoMaterial() {
        return noMaterialMap().getColor();
    }

    private static ShadowMap noMaterialMap() {
        if (noMaterialMap == null) {
            noMaterialMap = new ShadowMap(1, 1, true, "No material");
            noMaterialMap.update(() -> "Clear missing material", new Vector4f(0.0F), pass -> Unit.INSTANCE);
        }

        return noMaterialMap;
    }

    /** Whether any of the light on screen is ray traced. */
    public static boolean isTraced(RaytracedLight light) {
        return shareOf(light, shadows) > 0.0F && shadows != shadowMaps;
    }

    /** How much of a light is drawn with a provider. All are 0 if the light can't be drawn yet. */
    private static float shareOf(RaytracedLight light, LightShadowProvider provider) {
        // ray tracing can fail in the middle of a frame
        float traced = shadows != shadowMaps && shadows.isReady(light) ? tracedShare(light, 0.0F) : 0.0F;

        if (provider != shadowMaps) {
            return traced;
        }

        return shadowMaps.isReady(light) ? 1.0F - traced : 0.0F;
    }

    private static float tracedShare(RaytracedLight light, float ifUnknown) {
        Float share = light.getTracedShare();
        return share == null ? ifUnknown : share;
    }

    private static List<LightShadowProvider> providers() {
        return shadows == shadowMaps ? List.of(shadowMaps) : List.of(shadows, shadowMaps);
    }

    /** For everything that happens outside of render passes. */
    public static void prepare(LightFrame frame) {
        if (VibrancySettings.raytracedLightsEnabled) {
            for (BlockLightStorage storage : Vibrancy.allBlockLightStorages()) {
                lights.addAll(storage.raytracedLights.values());
            }
        } else {
            shadowMaps.close();
            EntityShadowMaps.close();
        }

        for (RaytracedLight light : lights) {
            light.updateDistance(frame.camera);
        }

        lights.sort(BY_DISTANCE);

        total = lights.size();
        collected = 0;

        for (RaytracedLight light : lights) {
            if (collected >= COLLECTS_PER_FRAME) {
                break;
            }

            if (light.collectDirty) {
                light.collect();
                collected++;
            }
        }

        for (RaytracedLight light : lights) {
            if (!light.collectDirty && !light.isCulled(frame.viewport)) {
                onScreen.add(light);
            }
        }

        visible.clear();
        visible.addAll(onScreen.subList(0, Math.min(onScreen.size(), VibrancySettings.maxRaytracedLights)));
        updateLimitFades(onScreen.size());

        for (RaytracedLight light : visible) {
            light.prepareDraws();
        }

        noMaterialMap(); // drawn once, which can't happen in the render passes that need it
        updateShadows(frame);
        EntityShadowMaps.update(shadows.hasEntityShadows() ? List.of() : visible, frame);

        lights.clear();
        onScreen.clear();
    }

    private static void updateShadows(LightFrame frame) {
        boolean wasRayTracing = shadows != shadowMaps;

        if (RayTracing.INSTANCE.provider(shadowMaps) == null) {
            // global illumination can need the terrain without any light doing so
            RayTracing.INSTANCE.update(List.of(), List.of(), frame);
        } else {
            RayTracing.INSTANCE.update(chooseTraced(), visible, frame);
        }

        // asked again, as it can fail in the update
        LightShadowProvider tracing = RayTracing.INSTANCE.provider(shadowMaps);
        shadows = tracing == null ? shadowMaps : tracing;

        if (shadows == shadowMaps) {
            if (wasRayTracing) {
                shadowMaps.catchUp();
            }

            for (RaytracedLight light : visible) {
                light.setTracedShare(0.0F);
            }

            shadowMaps.update(lights, visible, frame);
        } else {
            updateMapsBesideRays(frame);
        }
    }

    /** The nearest lights, and those that are on their way to a shadow map until they got there. */
    private static List<RaytracedLight> chooseTraced() {
        List<Double> distances = new ArrayList<>(lights.size());

        for (RaytracedLight light : lights) {
            distances.add(light.distanceSquared);
        }

        int nearest = RayBudget.INSTANCE.count(distances, VibrancySettings.maxRayTracedLights, VibrancySettings.rayTracedLightDistance);

        for (int index = 0; index < lights.size(); index++) {
            lights.get(index).setWantsRays(index < nearest);
        }

        List<RaytracedLight> traced = new ArrayList<>(lights.subList(0, nearest));

        for (RaytracedLight light : visible) {
            if (!light.getWantsRays() && tracedShare(light, 0.0F) > 0.0F) {
                traced.add(light);
            }
        }

        return traced;
    }

    /** Every light that isn't only drawn with rays needs a shadow map. */
    private static void updateMapsBesideRays(LightFrame frame) {
        if (VibrancySettings.raysOnlyAtShadowEdges) {
            shadowMaps.update(lights, visible, frame);
        } else {
            List<RaytracedLight> mapped = new ArrayList<>();

            for (RaytracedLight light : visible) {
                if (!light.getWantsRays() || !shadows.isReady(light) || tracedShare(light, 1.0F) < 1.0F) {
                    mapped.add(light);
                }
            }

            // off screen too, so that turning around doesn't show unlit places
            Set<RaytracedLight> withoutRays = new LinkedHashSet<>(mapped);

            for (RaytracedLight light : lights) {
                if (!light.getWantsRays()) {
                    withoutRays.add(light);
                }
            }

            List<RaytracedLight> kept = new ArrayList<>(withoutRays);
            shadowMaps.update(kept, mapped, frame);
            shadowMaps.retain(kept);
        }

        for (RaytracedLight light : visible) {
            light.setTracedShare(RayBudget.INSTANCE.share(
                    light.getTracedShare(), light.getWantsRays(), shadows.isReady(light), shadowMaps.isReady(light), frameSeconds));
        }
    }

    private static void updateLimitFades(int count) {
        long now = System.nanoTime();
        frameSeconds = (now - lastFrameTime) / 1e9F;
        lastFrameTime = now;
        frameCount++;

        for (int rank = 0; rank < visible.size(); rank++) {
            visible.get(rank).updateLimitFade(LightLimit.target(rank, count, VibrancySettings.maxRaytracedLights), frameCount, frameSeconds);
        }
    }

    /** Whether an entity in {@code box} could be lit or cast a shadow, going by the lights of the last frame. */
    public static boolean reaches(AABB box) {
        double distance = VibrancySettings.entityShadowDistance;

        for (RaytracedLight light : visible) {
            if (light.distanceSquared <= distance * distance && CubeShadowProjection.isInRadius(
                    light.info.radius,
                    box.minX - light.x,
                    box.minY - light.y,
                    box.minZ - light.z,
                    box.maxX - light.x,
                    box.maxY - light.y,
                    box.maxZ - light.z)) {
                return true;
            }
        }

        return false;
    }

    public static void render(RenderPass pass, LightFrame frame, boolean translucent) {
        if (!translucent) {
            rendered = 0;
        }

        for (LightShadowProvider provider : providers()) {
            if (isAnyDrawn(provider, translucent)) {
                render(pass, frame, provider, translucent);
            }
        }
    }

    private static boolean isAnyDrawn(LightShadowProvider provider, boolean translucent) {
        for (RaytracedLight light : visible) {
            if (isDrawn(light, provider, translucent)) {
                return true;
            }
        }

        return false;
    }

    private static boolean isDrawn(RaytracedLight light, LightShadowProvider provider, boolean translucent) {
        return (!translucent || light.getHasTranslucentDraws()) && shareOf(light, provider) > 0.0F;
    }

    private static void render(RenderPass pass, LightFrame frame, LightShadowProvider provider, boolean translucent) {
        RenderPipeline pipeline = LightPipelines.blockLight(provider, null, translucent);

        if (!LightPipelines.use(pass, pipeline)) {
            if (provider != shadowMaps && !SurfaceShading.INSTANCE.isUsedBy(pipeline)) {
                giveUpRays();
            }

            return;
        }

        bindTerrainTextures(pass);
        EntityShadowMaps.bind(pass);
        QuadIndices.bind(pass);
        boundGeometry = null;

        for (RaytracedLight light : visible) {
            if (!isDrawn(light, provider, translucent)) {
                continue;
            }

            // the game only animates sprites that are on screen in one of its own atlases
            for (TextureAtlasSprite sprite : light.getAnimatedTextures()) {
                SpriteUtil.INSTANCE.markSpriteActive(sprite);
            }

            // one that changes from one provider to the other is drawn twice
            if (light.render(pass, frame, provider, shareOf(light, provider), translucent) && !translucent && (provider != shadowMaps || !isTraced(light))) {
                rendered++;
            }
        }

        pass.disableScissor();
        boundGeometry = null;
    }

    /** For when the driver rejected one of the shaders with rays. Everything has shadow maps from then on. */
    public static void giveUpRays() {
        RayTracing.INSTANCE.fail(new IllegalStateException("the graphics driver rejected the ray tracing shader"));
    }

    /** Only for {@link RaytracedLight#render}. */
    public static void bindGeometry(RenderPass pass, GpuBuffer buffer) {
        if (boundGeometry != buffer) {
            pass.setVertexBuffer(0, buffer.slice());
            boundGeometry = buffer;
        }
    }

    public static void renderEntities(RenderPass pass, LightFrame frame, boolean translucent) {
        if (!hasVisibleEntities(translucent)) {
            return;
        }

        List<LightShadowProvider> providers = providers();
        EntityShadowMaps.bind(pass);

        for (RaytracedLight light : visible) {
            for (LightShadowProvider provider : providers) {
                float share = shareOf(light, provider);

                if (share > 0.0F) {
                    light.renderDynamic(pass, frame, provider, share, translucent);
                }
            }
        }

        pass.disableScissor();
    }

    private static boolean hasVisibleEntities(boolean translucent) {
        for (EntityGeometry.Entry entry : EntityGeometry.getEntries()) {
            if (entry.isVisible && entry.hasDraws(translucent)) {
                return true;
            }
        }

        return false;
    }

    /** Binds the shadows of one light and returns the flags to pass to the shader. Those of entities are bound for all lights. */
    public static int bindShadows(RenderPass pass, RaytracedLight light, LightShadowProvider provider) {
        int flags = provider.bind(pass, light);
        EntityShadowMaps.Row entityShadows = light.getEntityShadows();
        return entityShadows == null ? flags : flags | entityShadows.flags();
    }

    /** Blocks near the light changed. */
    public static void invalidate(RaytracedLight light) {
        shadowMaps.invalidate(light);

        if (shadows != shadowMaps) {
            shadows.invalidate(light);
        }
    }

    public static void release(RaytracedLight light) {
        shadowMaps.release(light);

        if (shadows != shadowMaps) {
            shadows.release(light);
        }

        EntityShadowMaps.release(light);
    }

    /** Frees everything that is kept for lights, until the next {@link #prepare}. */
    public static void stop() {
        RayTracing.INSTANCE.close();
        shadows = shadowMaps;
        visible.clear();
        shadowMaps.close();
        shadowMaps.catchUp();
    }

    /** When the game exits. */
    public static void close() {
        stop();
        EntityShadowMaps.close();
        noMaterialMap().close();
        ShadowMap.getEmpty().close();
    }

    @SuppressWarnings("deprecation")
    public static void bindTerrainTextures(RenderPass pass) {
        TextureManager textures = Minecraft.getInstance().getTextureManager();
        GpuSampler sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true);

        pass.setUniform("u_BlockTex", textures.getTexture(TextureAtlas.LOCATION_BLOCKS).textureView(), sampler);
        pass.setUniform("u_MaterialTex", textures.getTexture(Vibrancy.materialAtlasLocation).textureView(), sampler);
        SurfaceShading.INSTANCE.bind(pass);
    }
}
