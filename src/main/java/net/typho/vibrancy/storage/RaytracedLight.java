package net.typho.vibrancy.storage;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.render.BlockLightRenderer;
import com.thenathe.vibrancyvulkanized.render.CubeShadowProjection;
import com.thenathe.vibrancyvulkanized.render.DrawList;
import com.thenathe.vibrancyvulkanized.render.EntityBatch;
import com.thenathe.vibrancyvulkanized.render.EntityGeometry;
import com.thenathe.vibrancyvulkanized.render.EntityShadowMaps;
import com.thenathe.vibrancyvulkanized.render.LightFrame;
import com.thenathe.vibrancyvulkanized.render.LightLimit;
import com.thenathe.vibrancyvulkanized.render.LightPipelines;
import com.thenathe.vibrancyvulkanized.render.LightShadowProvider;
import com.thenathe.vibrancyvulkanized.render.PushConstants;
import com.thenathe.vibrancyvulkanized.render.QuadDraws;
import com.thenathe.vibrancyvulkanized.render.ScissorRect;
import com.thenathe.vibrancyvulkanized.rt.RayBudget;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.LocalSectionIndex;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataUnsafe;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.typho.vibrancy.BlockLightType;
import net.typho.vibrancy.Vibrancy;
import net.typho.vibrancy.ext.RenderRegionExt;
import net.typho.vibrancy.ext.SpriteContentsExt;
import net.typho.vibrancy.mixin.collection.RenderRegionAccessor;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

public class RaytracedLight implements AutoCloseable {
    /**
     * The farthest a light can be set to reach, in blocks. That is the width of a section, so a light only ever touches its
     * own section and those next to it, and nothing further away is searched for geometry, entities or changed blocks.
     */
    public static final int MAX_LIGHT_RADIUS = 16;

    private static int count;

    public final BlockPos pos;
    public final BlockState state;
    public final BlockLightType.Raytraced.Info info;

    // debug info
    public int numCollects;
    public int numUpdates;

    /** Set when sections were added, removed or rebuilt nearby. */
    public boolean collectDirty = true;

    public final double x;
    public final double y;
    public final double z;

    public double distanceSquared;

    private float limitFade = 1f;
    private long lastVisible = Long.MIN_VALUE;

    private boolean wantsRays;
    private @Nullable Float tracedShare;
    private EntityShadowMaps.@Nullable Row entityShadows;

    private Collection<TextureAtlasSprite> animatedTextures = List.of();
    private boolean animatedCutout;
    private Map<RenderRegion, List<RenderSection>> sections = Map.of();
    /** The same as {@link #sections}, for going through all of them. */
    private List<RenderSection> allSections = List.of();
    private final List<RegionDraws> draws = new ArrayList<>();
    private boolean hasTranslucentDraws;

    public RaytracedLight(BlockPos pos, BlockState state, BlockLightType.Raytraced.Info info) {
        this.pos = pos;
        this.state = state;
        this.info = info;
        x = pos.getX() + (double) info.offset().x();
        y = pos.getY() + (double) info.offset().y();
        z = pos.getZ() + (double) info.offset().z();
        count++;
    }

    private record RegionDraws(RenderRegion region, int version, @Nullable DrawList solid, @Nullable DrawList translucent) {
    }

    /** How many there are at the moment. */
    public static int getCount() {
        return count;
    }

    /** Below 1 for the furthest lights when there are too many, see {@link LightLimit}. */
    public float getLimitFade() {
        return limitFade;
    }

    /** Set every frame, see {@link RayBudget}. */
    public boolean getWantsRays() {
        return wantsRays;
    }

    public void setWantsRays(boolean wantsRays) {
        this.wantsRays = wantsRays;
    }

    /** How much of the light has ray traced shadows, the rest uses its shadow map. Null if it just came into view. */
    public @Nullable Float getTracedShare() {
        return tracedShare;
    }

    public void setTracedShare(@Nullable Float tracedShare) {
        this.tracedShare = tracedShare;
    }

    /** Null while no entity casts a shadow from this light. */
    public EntityShadowMaps.@Nullable Row getEntityShadows() {
        return entityShadows;
    }

    public void setEntityShadows(EntityShadowMaps.@Nullable Row entityShadows) {
        this.entityShadows = entityShadows;
    }

    public Collection<TextureAtlasSprite> getAnimatedTextures() {
        return animatedTextures;
    }

    public boolean getAnimatedCutout() {
        return animatedCutout;
    }

    public Map<RenderRegion, List<RenderSection>> getSections() {
        return sections;
    }

    public boolean getHasTranslucentDraws() {
        return hasTranslucentDraws;
    }

    @Override
    public void close() {
        count--;
        BlockLightRenderer.INSTANCE.release(this);
        closeDraws();
    }

    private void closeDraws() {
        for (RegionDraws inRegion : draws) {
            if (inRegion.solid != null) {
                inRegion.solid.close();
            }

            if (inRegion.translucent != null) {
                inRegion.translucent.close();
            }
        }

        draws.clear();
        hasTranslucentDraws = false;
    }

    public void updateDistance(CameraTransform camera) {
        distanceSquared = Mth.square(x - camera.x) + Mth.square(y - camera.y) + Mth.square(z - camera.z);
    }

    /** {@code frame} counts up by one with every frame. A light that just came into view doesn't have to fade in. */
    public void updateLimitFade(float target, long frame, float seconds) {
        if (lastVisible == frame - 1) {
            limitFade = LightLimit.INSTANCE.approach(limitFade, target, seconds);
        } else {
            limitFade = target;
            tracedShare = null;
        }

        lastVisible = frame;
    }

    public boolean isCulled(Viewport viewport) {
        for (RenderSection section : allSections) {
            if (Vibrancy.isVisible(section, viewport)) {
                return false;
            }
        }

        return true;
    }

    /** Whether any part of a section can be lit. Sections keep a block of slack for models that reach out of them. */
    public boolean reaches(RenderSection section) {
        return CubeShadowProjection.INSTANCE.isInRadius(
                info.radius(),
                section.getOriginX() - 1 - x,
                section.getOriginY() - 1 - y,
                section.getOriginZ() - 1 - z,
                section.getOriginX() + 17 - x,
                section.getOriginY() + 17 - y,
                section.getOriginZ() + 17 - z
        );
    }

    public void collect() {
        var sectionManager = Vibrancy.getSectionManager();

        if (sectionManager == null) {
            return;
        }

        var regions = sectionManager.regions;
        var found = new LinkedHashMap<RenderRegion, List<RenderSection>>();
        int radius = (int) Math.ceil(info.radius()) + 1;

        for (int chunkX = (pos.getX() - radius) >> 4; chunkX <= (pos.getX() + radius) >> 4; chunkX++) {
            for (int chunkY = (pos.getY() - radius) >> 4; chunkY <= (pos.getY() + radius) >> 4; chunkY++) {
                for (int chunkZ = (pos.getZ() - radius) >> 4; chunkZ <= (pos.getZ() + radius) >> 4; chunkZ++) {
                    var region = regions.getForChunk(chunkX, chunkY, chunkZ);

                    if (region == null) {
                        continue;
                    }

                    var section = ((RenderRegionAccessor) region).vibrancy$sections()[LocalSectionIndex.pack(chunkX, chunkY, chunkZ)];

                    if (section != null && reaches(section)) {
                        found.computeIfAbsent(region, key -> new ArrayList<>()).add(section);
                    }
                }
            }
        }

        sections = found;
        allSections = new ArrayList<>();
        found.values().forEach(allSections::addAll);

        collectAnimatedTextures();
        closeDraws();
        collectDirty = false;
        numCollects++;
    }

    private void collectAnimatedTextures() {
        // whether each of them has translucent parts
        var textures = new LinkedHashMap<TextureAtlasSprite, Boolean>();

        sections.forEach((region, sections) -> {
            for (RenderSection section : sections) {
                var sprites = region.getAnimatedSprites(section.getSectionIndex());

                if (sprites == null) {
                    continue;
                }

                for (TextureAtlasSprite sprite : sprites) {
                    if (((SpriteContentsExt) sprite.contents()).vibrancy$isMeaningfullyAnimated()) {
                        textures.put(sprite, sprite.contents().transparency().hasTranslucent());
                    }
                }
            }
        });

        animatedCutout = textures.containsValue(false);

        if (textures.isEmpty()) {
            animatedTextures = List.of();
            return;
        }

        var transmissionAtlas = Vibrancy.getTransmissionAtlas();
        var transmissionSprites = new ArrayList<TextureAtlasSprite>(textures.size());

        for (TextureAtlasSprite sprite : textures.keySet()) {
            transmissionSprites.add(transmissionAtlas.getSprite(sprite.contents().name()));
        }

        animatedTextures = transmissionSprites;
    }

    /** Draw lists point into Sodium's buffers, so they are rebuilt whenever something in those moved. */
    public void prepareDraws() {
        if (areDrawsCurrent()) {
            return;
        }

        closeDraws();

        sections.forEach((region, sections) -> {
            // faces pointing away from the light can't be lit, unless it shines through them
            DrawList solid = collectDraws(region, sections, Vibrancy.solidPasses, true);
            DrawList translucent = collectDraws(region, sections, Vibrancy.translucentPasses, false);

            draws.add(new RegionDraws(region, ((RenderRegionExt) region).vibrancy$getGeometryVersion(), solid, translucent));
            hasTranslucentDraws = hasTranslucentDraws || translucent != null;
        });
    }

    private boolean areDrawsCurrent() {
        if (draws.size() != sections.size()) {
            return false;
        }

        for (RegionDraws inRegion : draws) {
            if (inRegion.version != ((RenderRegionExt) inRegion.region).vibrancy$getGeometryVersion()) {
                return false;
            }
        }

        return true;
    }

    private @Nullable DrawList collectDraws(RenderRegion region, List<RenderSection> sections, List<TerrainRenderPass> passes, boolean onlyFacingLight) {
        for (TerrainRenderPass pass : passes) {
            var storage = region.getStorage(pass);

            if (storage == null) {
                continue;
            }

            for (RenderSection section : sections) {
                long pMeshData = storage.getDataPointer(section.getSectionIndex());
                int facings = onlyFacingLight
                        ? DefaultChunkRenderer.getVisibleFaces(pos.getX(), pos.getY(), pos.getZ(), section.getChunkX(), section.getChunkY(), section.getChunkZ())
                        : ModelQuadFacing.ALL;
                int mask = SectionRenderDataUnsafe.getSliceMask(pMeshData) & facings;

                if (mask != 0) {
                    DrawList.Builder.INSTANCE.add(pMeshData, mask);
                }
            }
        }

        return DrawList.Builder.INSTANCE.build();
    }

    /** Colour for this frame, flickering lights change it a little over time. */
    private Vector3f color(LightFrame frame, float share) {
        float brightness = VibrancySettings.raytracedLightBrightness * limitFade * share;

        if (info.flicker() > 0f) {
            float time = (frame.gameTime % 24000L + frame.partialTick) / 20f * 4f;
            float step = (float) Math.floor(time);
            float noise = Mth.lerp(time - step, noise((int) step), noise((int) step + 1));
            brightness *= 1 + info.flicker() * VibrancySettings.flickerStrength * (noise * 2 - 1);
        }

        return info.color().mul(brightness, new Vector3f());
    }

    private float entityShadowRow() {
        return entityShadows == null ? 0f : entityShadows.index;
    }

    private static float specularStrength() {
        return VibrancySettings.specularEnabled ? VibrancySettings.specularStrength : 0f;
    }

    private float noise(int step) {
        int hash = Mth.murmurHash3Mixer(pos.hashCode() + step * -0x61c88647);
        return (hash >>> 8) / (float) (1 << 24);
    }

    private boolean setScissor(RenderPass pass, LightFrame frame) {
        var rect = ScissorRect.Companion.aroundCube(
                frame.viewProjection,
                (float) (x - frame.camera.x),
                (float) (y - frame.camera.y),
                (float) (z - frame.camera.z),
                info.radius(),
                frame.screenWidth,
                frame.screenHeight
        );

        if (rect == null) {
            return false;
        }

        pass.enableScissor(rect.x, rect.y, rect.width, rect.height);
        return true;
    }

    /** {@code share} is how much of the light to add, the rest comes from drawing it with another provider. */
    public boolean render(RenderPass pass, LightFrame frame, LightShadowProvider shadows, float share, boolean translucent) {
        if (!setScissor(pass, frame)) {
            return false;
        }

        int flags = BlockLightRenderer.INSTANCE.bindShadows(pass, this, shadows);
        Vector3f color = color(frame, share);

        for (RegionDraws inRegion : draws) {
            RenderRegion region = inRegion.region;
            DrawList list = translucent ? inRegion.translucent : inRegion.solid;
            var resources = region.getResources();

            if (list == null || resources == null) {
                continue;
            }

            PushConstants constants = PushConstants.INSTANCE.begin()
                    .vec4(
                            region.getOriginX() - frame.camera.intX,
                            region.getOriginY() - frame.camera.intY,
                            region.getOriginZ() - frame.camera.intZ,
                            info.radius()
                    )
                    .vec4(
                            pos.getX() - region.getOriginX() + info.offset().x(),
                            pos.getY() - region.getOriginY() + info.offset().y(),
                            pos.getZ() - region.getOriginZ() + info.offset().z(),
                            flags
                    )
                    .vec4(color.x, color.y, color.z, specularStrength())
                    .vec4(frame.ageOf(region), region.getId(), VibrancySettings.specularExponent, entityShadowRow());
            shadows.writeShadowData(constants, this);
            constants.push(pass);
            BlockLightRenderer.INSTANCE.bindGeometry(pass, resources.getGeometryBuffer());
            list.draw(pass);
        }

        return true;
    }

    public void renderDynamic(RenderPass pass, LightFrame frame, LightShadowProvider shadows, float share, boolean translucent) {
        if (!isAnyLit(translucent) || !setScissor(pass, frame)) {
            return;
        }

        int flags = BlockLightRenderer.INSTANCE.bindShadows(pass, this, shadows);
        Vector3f color = color(frame, share);
        VertexFormat format = null;
        boolean isUsable = false;

        // the same as EntityGeometry.drawBatches, which can't be left from the middle
        for (EntityBatch batch : EntityGeometry.INSTANCE.getBatches()) {
            if (batch.key.isTranslucent != translucent) {
                continue;
            }

            if (batch.key.format != format) {
                format = batch.key.format;
                isUsable = LightPipelines.INSTANCE.use(pass, LightPipelines.INSTANCE.blockLight(shadows, format, translucent));

                if (isUsable) {
                    EntityGeometry.INSTANCE.bindVertices(pass);
                } else if (shadows != BlockLightRenderer.INSTANCE.getShadowMaps()) {
                    // frees what the shader reads, so the rest has to come from the shadow map, which is drawn with next
                    BlockLightRenderer.INSTANCE.giveUpRays();
                    return;
                }
            }

            if (isUsable && collectLit(batch, translucent)) {
                PushConstants constants = PushConstants.INSTANCE.begin()
                        .vec4(0f, 0f, 0f, info.radius())
                        .vec4(
                                (float) (x - frame.camera.x),
                                (float) (y - frame.camera.y),
                                (float) (z - frame.camera.z),
                                flags
                        )
                        .vec4(color.x, color.y, color.z, specularStrength())
                        .vec4(0f, 0f, VibrancySettings.specularExponent, entityShadowRow());
                shadows.writeShadowData(constants, this);
                constants.push(pass);
                batch.bindTexture(pass);
                batch.bindMaterial(pass);
                QuadDraws.INSTANCE.draw(pass);
            }
        }
    }

    /** Adds the parts of all lit entities to {@link QuadDraws}. Returns false if there are none. */
    private boolean collectLit(EntityBatch batch, boolean translucent) {
        for (int part = 0; part < batch.getSize(); part++) {
            if (isLit(batch.entry(part), translucent)) {
                batch.collect(part);
            }
        }

        return !QuadDraws.INSTANCE.isEmpty();
    }

    private boolean isAnyLit(boolean translucent) {
        for (EntityGeometry.Entry entity : EntityGeometry.INSTANCE.getEntries()) {
            if (isLit(entity, translucent)) {
                return true;
            }
        }

        return false;
    }

    private boolean isLit(EntityGeometry.Entry entity, boolean translucent) {
        return entity.isVisible && entity.hasDraws(translucent) && entity.isReachedBy(this);
    }
}
