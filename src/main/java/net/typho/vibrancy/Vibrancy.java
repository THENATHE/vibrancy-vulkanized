package net.typho.vibrancy;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.ambient.AmbientLight;
import com.thenathe.vibrancyvulkanized.ambient.AmbientTerrain;
import com.thenathe.vibrancyvulkanized.ambient.EntityIllumination;
import com.thenathe.vibrancyvulkanized.config.VibrancyConfig;
import com.thenathe.vibrancyvulkanized.render.BlockLightRenderer;
import com.thenathe.vibrancyvulkanized.render.EntityGeometry;
import com.thenathe.vibrancyvulkanized.render.EntityMaterials;
import com.thenathe.vibrancyvulkanized.render.EntityShadowMaps;
import com.thenathe.vibrancyvulkanized.render.LightFrame;
import com.thenathe.vibrancyvulkanized.render.LightPipelines;
import com.thenathe.vibrancyvulkanized.render.QuadIndices;
import com.thenathe.vibrancyvulkanized.render.SpriteScaling;
import com.thenathe.vibrancyvulkanized.render.SubtleLightAtlas;
import com.thenathe.vibrancyvulkanized.render.TranslucentDepth;
import com.thenathe.vibrancyvulkanized.rt.RayTracing;
import com.thenathe.vibrancyvulkanized.surface.SurfaceFiles;
import com.thenathe.vibrancyvulkanized.surface.SurfaceShading;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.render.viewport.ViewportProvider;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.CommonLifecycleEvents;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.fabric.api.resource.v1.reloader.ResourceReloaderKeys;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.core.registries.BuiltInClientRegistries;
import net.minecraft.client.core.registries.ClientRegistries;
import net.minecraft.client.gui.components.debug.DebugScreenEntry;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.phys.Vec3;
import net.typho.vibrancy.debug.VibrancyDebugInfo;
import net.typho.vibrancy.ext.RenderRegionExt;
import net.typho.vibrancy.ext.SpriteContentsExt;
import net.typho.vibrancy.mixin.atlas.AnimatedTextureAccessor;
import net.typho.vibrancy.mixin.atlas.SpriteContentsAccessor;
import net.typho.vibrancy.mixin.collection.SodiumWorldRendererAccessor;
import net.typho.vibrancy.mixin.render.RenderSectionManagerAccessor;
import net.typho.vibrancy.storage.BlockLightStorage;
import net.typho.vibrancy.storage.RaytracedLight;
import net.typho.vibrancy.storage.SubtleLightStorage;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

public final class Vibrancy implements ClientModInitializer {
    public static final String MOD_ID = "vibrancy";

    public static final Identifier transmissionAtlasLocation = id("textures/atlas/blocks/transmission.png");
    public static final Identifier transmissionAtlasId = id("blocks/transmission");
    public static final Identifier materialAtlasLocation = id("textures/atlas/blocks/material.png");
    public static final Identifier materialAtlasId = id("blocks/material");

    public static final KeyMapping debugReloadSelectedLight = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.vibrancy.debug.reload_selected_light",
            InputConstants.KEY_F8,
            KeyMapping.Category.DEBUG
    ));

    public static final List<TerrainRenderPass> solidPasses = List.of(DefaultTerrainRenderPasses.SOLID, DefaultTerrainRenderPasses.CUTOUT);
    public static final List<TerrainRenderPass> translucentPasses = List.of(DefaultTerrainRenderPasses.TRANSLUCENT);

    public static int sectionsChangedThisFrame;
    private static int sectionsChangedLastFrame;
    public static int drawCallsThisFrame;

    public static final ResourceKey<DebugScreenEntry> debugInfo = ResourceKey.create(ClientRegistries.DEBUG_SCREEN_ENTRY, id("info"));

    private static @Nullable LightFrame frame;
    /** What the translucent half of this frame is drawn with, see {@link #beginTranslucent}. */
    private static @Nullable RenderPass translucentPass;

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }

    public static int getSectionsChangedLastFrame() {
        return sectionsChangedLastFrame;
    }

    /** Null until a level is loaded. */
    public static @Nullable RenderSectionManager getSectionManager() {
        var renderer = (SodiumWorldRendererAccessor) SodiumWorldRenderer.instanceNullable();
        return renderer == null ? null : renderer.vibrancy$renderSectionManager();
    }

    /** Same layout as the block atlas, but with what light passing through a block is multiplied by. */
    public static TextureAtlas getTransmissionAtlas() {
        return Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(transmissionAtlasId);
    }

    public static boolean isVisible(RenderSection section, @Nullable Viewport viewport) {
        var sectionManager = (RenderSectionManagerAccessor) getSectionManager();
        var tree = sectionManager == null ? null : sectionManager.vibrancy$renderTree();

        return tree != null
                && !section.isInvisible()
                && (viewport == null || viewport.isBoxVisible(section.getCenterX(), section.getCenterY(), section.getCenterZ()))
                && tree.tree.isSectionPresent(section.getChunkX(), section.getChunkY(), section.getChunkZ());
    }

    public static SpriteContents copyWithName(SpriteContents contents, Identifier name) {
        var size = new FrameSize(contents.width(), contents.height());
        return copyWithImage(contents, name, size, ((SpriteContentsAccessor) contents).vibrancy$originalImage());
    }

    /**
     * An overlay goes where the main sprite is, so it has to be as large. Overlays are drawn for the game's own textures, and
     * resource packs can have larger ones. Closes the old contents if it returns new ones.
     */
    public static SpriteContents scaledTo(SpriteContents contents, int width, int height) {
        if (contents.width() == width && contents.height() == height) {
            return contents;
        }

        NativeImage image = ((SpriteContentsAccessor) contents).vibrancy$originalImage();
        NativeImage scaled = SpriteScaling.INSTANCE.scale(image, contents.width(), contents.height(), width, height);
        SpriteContents copy = copyWithImage(contents, contents.name(), new FrameSize(width, height), scaled);
        contents.close();
        return copy;
    }

    private static SpriteContents copyWithImage(SpriteContents contents, Identifier name, FrameSize size, NativeImage image) {
        var copy = new SpriteContents(name, size, image);
        var animation = ((SpriteContentsAccessor) contents).vibrancy$animatedTexture();

        if (animation != null) {
            var accessor = (AnimatedTextureAccessor) animation;
            ((SpriteContentsExt) copy).vibrancy$animatedTexture(AnimatedTextureAccessor.vibrancy$init(
                    copy,
                    animation.frames,
                    accessor.vibrancy$frameRowSize(),
                    accessor.vibrancy$interpolateFrames()
            ));
        }

        return copy;
    }

    public static SpriteContents getMissingSpriteForOverlay(String overlayType, TextureAtlasSprite mainSprite, Identifier name) {
        SpriteContents contents = mainSprite.contents();

        return switch (overlayType) {
            case "transmission" -> copyWithName(contents, name);
            case "material" -> new SpriteContents(
                    name,
                    new FrameSize(contents.width(), contents.height()),
                    new NativeImage(contents.width(), contents.height(), true)
            );
            default -> throw new IllegalArgumentException(overlayType);
        };
    }

    private static BlockLightStorage blockLightStorage(RenderRegion region) {
        return ((RenderRegionExt) region).vibrancy$getBlockLightStorage();
    }

    public static @Nullable RaytracedLight getBlockLightAt(BlockPos pos) {
        var sectionManager = getSectionManager();
        var region = sectionManager == null ? null : sectionManager.regions.getForChunk(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        return region == null ? null : blockLightStorage(region).raytracedLights.get(pos);
    }

    public static List<BlockLightStorage> allBlockLightStorages() {
        var sectionManager = getSectionManager();

        if (sectionManager == null) {
            return List.of();
        }

        var regions = sectionManager.regions.getLoadedRegions();
        var storages = new ArrayList<BlockLightStorage>(regions.size());

        for (RenderRegion region : regions) {
            storages.add(blockLightStorage(region));
        }

        return storages;
    }

    public static void onSectionAdded(RenderSection section) {
        sectionsChangedThisFrame++;
        invalidateLightsNear(section);
    }

    public static void onSectionChanged(RenderSection section) {
        sectionsChangedThisFrame++;

        if (section.getRegion() != null) {
            ((RenderRegionExt) section.getRegion()).vibrancy$onGeometryChanged();
            blockLightStorage(section.getRegion()).updateLights(section);
        }

        invalidateLightsNear(section);
    }

    /** Lights reach at most one section further than their own, so only regions that contain neighbours are looked at. */
    private static void invalidateLightsNear(RenderSection section) {
        var sectionManager = getSectionManager();

        if (sectionManager == null) {
            return;
        }

        var seen = new ArrayList<RenderRegion>();

        for (int i = 0; i < SubtleLightStorage.NEIGHBORS; i++) {
            var pos = SubtleLightStorage.neighbor(section.getPosition(), i);
            var region = sectionManager.regions.getForChunk(pos.x(), pos.y(), pos.z());

            if (region != null && !seen.contains(region)) {
                seen.add(region);
                blockLightStorage(region).invalidateNear(section);
            }
        }
    }

    private static LightFrame createFrame(LevelRenderState state) {
        var camera = state.cameraRenderState;
        var target = Minecraft.getInstance().gameRenderer.mainRenderTarget();

        return new LightFrame(
                new CameraTransform(camera.pos.x, camera.pos.y, camera.pos.z),
                ((ViewportProvider) camera.cullFrustum).sodium$createViewport(),
                camera.projectionMatrix.mul(camera.viewRotationMatrix, new Matrix4f()),
                target.width,
                target.height,
                state.gameTime,
                Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false)
        );
    }

    private static void extractEntities(Vec3 camera) {
        if (!VibrancySettings.enabled) {
            return;
        }

        int skyDistance = SkyLight.isRendered() ? VibrancySettings.skyLightEntityShadowDistance : 0;
        int blockLightDistance = BlockLightRenderer.INSTANCE.getVisible().isEmpty() ? 0 : VibrancySettings.entityShadowDistance + RaytracedLight.MAX_LIGHT_RADIUS;
        int litDistance = EntityIllumination.INSTANCE.isActive() ? EntityIllumination.DISTANCE : 0;

        EntityGeometry.INSTANCE.extract(
                camera,
                Math.max(skyDistance, blockLightDistance),
                litDistance,
                box -> box.distanceToSqr(camera) <= skyDistance * skyDistance || BlockLightRenderer.INSTANCE.reaches(box)
        );
    }

    /** Lets go of all that is worked out from the level again once it is needed. Does nothing if it already has. */
    private static void stop() {
        AmbientLight.INSTANCE.stop();
        BlockLightRenderer.INSTANCE.stop();
        EntityShadowMaps.INSTANCE.close();
        EntityGeometry.INSTANCE.stop();
        SubtleLightStorage.stop();
        SkyLight.stop();
        SurfaceShading.INSTANCE.close();
    }

    /** Everything that needs render passes of its own. */
    private static void prepare(LevelRenderState state) {
        frame = null;
        var sectionManager = getSectionManager();

        if (!VibrancySettings.enabled || sectionManager == null) {
            stop();
            return;
        }

        LightFrame prepared = createFrame(state);

        EntityGeometry.INSTANCE.build();
        BlockLightRenderer.INSTANCE.prepare(prepared);

        if (VibrancySettings.subtleLightsEnabled) {
            SubtleLightStorage.prepare(prepared);
        }

        SkyLight.prepare(prepared);
        SurfaceShading.INSTANCE.prepare();
        AmbientLight.INSTANCE.prepare(prepared, sectionManager);
        QuadIndices.INSTANCE.upload();
        // only once all of it worked
        frame = prepared;
    }

    private static void bindSodiumUniforms(RenderPass pass) {
        var uniforms = ((SodiumWorldRendererAccessor) SodiumWorldRenderer.instance()).vibrancy$uniformBufferManager();

        pass.setUniform("u_Globals", uniforms.getUniformBuffer());
        pass.setUniform("u_SectionTimeInfo", uniforms.getSectionTimeInfo());
    }

    /** Lights the terrain that was just drawn. */
    private static void renderTerrain(RenderPass pass, boolean translucent) {
        if (frame == null || translucent && !VibrancySettings.translucentLightEnabled) {
            return;
        }

        bindSodiumUniforms(pass);
        BlockLightRenderer.INSTANCE.render(pass, frame, translucent);

        if (VibrancySettings.subtleLightsEnabled) {
            SubtleLightStorage.render(pass, frame, translucent);
        }

        SkyLight.render(pass, frame, translucent);
    }

    private static void renderEntities(RenderPass pass, boolean translucent) {
        if (frame == null) {
            return;
        }

        bindSodiumUniforms(pass);
        BlockLightRenderer.INSTANCE.renderEntities(pass, frame, translucent);
        SkyLight.renderEntities(pass, frame, translucent);
        EntityIllumination.INSTANCE.render(pass, translucent);
    }

    /**
     * With improved transparency the game blends all translucent surfaces at once and never writes their depth, so there is
     * no point in between where they could be lit one after the other. The nearest of them are lit afterwards instead.
     */
    public static void renderAfterImprovedTransparency(RenderTarget target, GpuTextureView waterMask) {
        if (frame != null) {
            try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                    () -> "Light on translucent surfaces",
                    RenderPassLayouts.COLOR_DEPTH,
                    target.getColorTextureView(),
                    Optional.empty(),
                    target.getDepthTextureView(),
                    OptionalDouble.empty()
            )) {
                pass.setUniform("WaterMaskSampler", waterMask, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
                bindSodiumUniforms(pass);
                TranslucentDepth.INSTANCE.render(pass, frame);
                renderTerrain(pass, true);
                renderEntities(pass, true);
            }
        }

        endFrame();
    }

    /**
     * Fabric's events keep handing out the pass that the frame began with. Another mod may have closed that one before the
     * translucent half to copy the scene, as LiteLights does, so this goes by the pass that the game itself draws with.
     */
    public static void beginTranslucent(RenderPass pass) {
        translucentPass = pass;
    }

    private static RenderPass translucentPassOr(RenderPass pass) {
        return translucentPass == null ? pass : translucentPass;
    }

    private static void endFrame() {
        EntityGeometry.INSTANCE.endFrame();
        frame = null;
        translucentPass = null;
    }

    @Override
    public void onInitializeClient() {
        VibrancyConfig.init();
        Registry.register(BuiltInClientRegistries.DEBUG_SCREEN_ENTRY, debugInfo, VibrancyDebugInfo.INSTANCE);

        registerRenderEvents();

        ClientTickEvents.END_CLIENT_TICK.register(minecraft -> {
            VibrancyDebugInfo.handleInput();

            // no frames are prepared in the menu, and the level that was left can't be freed as long as something holds it
            if (minecraft.level == null) {
                stop();
            }
        });

        ClientLifecycleEvents.CLIENT_STOPPING.register(minecraft -> {
            BlockLightRenderer.INSTANCE.close();
            SkyLight.getShadows().close();
            EntityGeometry.INSTANCE.close();
            SubtleLightAtlas.INSTANCE.close();
            AmbientLight.INSTANCE.stop();
            SurfaceShading.INSTANCE.close();
        });

        // also called on the server's thread in singleplayer
        CommonLifecycleEvents.TAGS_LOADED.register((registries, client) -> Minecraft.getInstance().execute(BlockLightInfoLoader::onTagsLoaded));

        RayTracing.INSTANCE.init();

        registerReloadListeners();
    }

    private static void registerRenderEvents() {
        LevelRenderEvents.END_EXTRACTION.register(context -> extractEntities(context.camera().position()));
        LevelRenderEvents.BEFORE_RENDER_PASS.register(context -> {
            drawCallsThisFrame = 0;
            prepare(context.levelState());
        });
        LevelRenderEvents.AFTER_OPAQUE_TERRAIN.register(context -> renderTerrain(context.renderPass(), false));
        LevelRenderEvents.AFTER_SOLID_FEATURES.register(context -> renderEntities(context.renderPass(), false));
        LevelRenderEvents.AFTER_TRANSLUCENT_FEATURES.register(context -> {
            if (context.oitStage() == null) {
                renderEntities(translucentPassOr(context.renderPass()), true);
            }
        });
        LevelRenderEvents.AFTER_TRANSLUCENT_TERRAIN.register(context -> {
            if (context.oitStage() == null) {
                renderTerrain(translucentPassOr(context.renderPass()), true);
            }
        });
        LevelRenderEvents.AFTER_RENDER_PASS.register(context -> {
            // otherwise the frame goes on in renderAfterImprovedTransparency
            if (!Minecraft.getInstance().gameRenderer.useImprovedTransparency()) {
                endFrame();
            }

            sectionsChangedLastFrame = sectionsChangedThisFrame;
            sectionsChangedThisFrame = 0;
        });
    }

    private static void registerReloadListeners() {
        var resources = ResourceLoader.get(PackType.CLIENT_RESOURCES);
        Identifier retryShaders = id("retry_shaders");

        resources.registerReloadListener(id("block_lights"), BlockLightInfoLoader.INSTANCE);
        resources.registerReloadListener(id("sky_lights"), SkyLightInfoLoader.INSTANCE);
        resources.registerReloadListener(id("entity_materials"), EntityMaterials.INSTANCE);
        resources.registerReloadListener(id("surfaces"), SurfaceFiles.INSTANCE);
        resources.registerReloadListener(retryShaders, (ResourceManagerReloadListener) manager -> {
            LightPipelines.INSTANCE.retry();
            EntityGeometry.INSTANCE.retry();
            AmbientTerrain.INSTANCE.retry();
            SurfaceShading.INSTANCE.retry();
        });
        resources.addListenerOrdering(ResourceReloaderKeys.Client.SHADERS, retryShaders);
    }
}
