package net.typho.vibrancy.storage;

import com.mojang.renderpearl.api.commands.RenderPass;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.render.DrawList;
import com.thenathe.vibrancyvulkanized.render.LightFrame;
import com.thenathe.vibrancyvulkanized.render.PushConstants;
import com.thenathe.vibrancyvulkanized.render.SubtleLightAtlas;
import java.util.List;
import net.caffeinemc.mods.sodium.client.render.chunk.LocalSectionIndex;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataUnsafe;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.typho.vibrancy.BlockLightType;
import net.typho.vibrancy.Vibrancy;
import net.typho.vibrancy.ext.RenderRegionExt;
import net.typho.vibrancy.mixin.collection.RenderRegionAccessor;
import org.jspecify.annotations.Nullable;

public class SubtleLightSection implements AutoCloseable {
    public static final int SIZE = 16 + 2; // padding

    private static int count;

    public final SectionPos pos;

    private SubtleLightAtlas.@Nullable Tile tile;
    public boolean updateDirty = true;

    private @Nullable RenderSection section;
    private @Nullable DrawList solidDraws;
    private @Nullable DrawList translucentDraws;
    private int drawsVersion;
    private @Nullable RenderSection drawsSection;

    // debug info
    public int numUpdates;

    public SubtleLightSection(SectionPos pos) {
        this.pos = pos;
        count++;
    }

    /** How many there are at the moment. */
    public static int getCount() {
        return count;
    }

    /** Null as long as no light reaches the section. */
    public SubtleLightAtlas.@Nullable Tile getTile() {
        return tile;
    }

    @Override
    public void close() {
        count--;
        closeDraws();
        solidDraws = null;
        translucentDraws = null;
        freeTile();
    }

    private void closeDraws() {
        if (solidDraws != null) {
            solidDraws.close();
        }

        if (translucentDraws != null) {
            translucentDraws.close();
        }
    }

    private void freeTile() {
        if (tile != null) {
            SubtleLightAtlas.INSTANCE.free(tile);
            tile = null;
        }
    }

    private @Nullable RenderSection findSection() {
        if (section != null && !section.isDisposed()) {
            return section;
        }

        var sectionManager = Vibrancy.getSectionManager();
        var region = sectionManager == null ? null : sectionManager.regions.getForChunk(pos.x(), pos.y(), pos.z());
        section = region == null ? null : ((RenderRegionAccessor) region).vibrancy$sections()[LocalSectionIndex.pack(pos.x(), pos.y(), pos.z())];
        return section;
    }

    public boolean isVisible(Viewport viewport) {
        RenderSection section = findSection();
        return section != null && Vibrancy.isVisible(section, viewport);
    }

    public double distanceSquared(CameraTransform camera) {
        return Mth.square(pos.minBlockX() + 8 - camera.x) + Mth.square(pos.minBlockY() + 8 - camera.y) + Mth.square(pos.minBlockZ() + 8 - camera.z);
    }

    /** Sodium reuses the space of rebuilt sections, so this follows the region's geometry version like raytraced lights do. */
    public void prepareDraws() {
        RenderSection section = findSection();

        if (section == null) {
            return;
        }

        int version = ((RenderRegionExt) section.getRegion()).vibrancy$getGeometryVersion();

        if (drawsSection == section && drawsVersion == version) {
            return;
        }

        closeDraws();
        solidDraws = collectDraws(section, Vibrancy.solidPasses);
        translucentDraws = collectDraws(section, Vibrancy.translucentPasses);
        drawsSection = section;
        drawsVersion = version;
    }

    private static @Nullable DrawList collectDraws(RenderSection section, List<TerrainRenderPass> passes) {
        for (TerrainRenderPass pass : passes) {
            var storage = section.getRegion().getStorage(pass);

            if (storage == null) {
                continue;
            }

            long pMeshData = storage.getDataPointer(section.getSectionIndex());
            int mask = SectionRenderDataUnsafe.getSliceMask(pMeshData);

            if (mask != 0) {
                DrawList.Builder.INSTANCE.add(pMeshData, mask);
            }
        }

        return DrawList.Builder.INSTANCE.build();
    }

    // The part of a neighbour that shines into this section's grid. The grid starts one block before the section, and lights
    // reach one block further than their own.
    private static int firstBlock(int offset) {
        return offset == -1 ? 14 : 0;
    }

    private static int lastBlock(int offset) {
        return offset == 1 ? 1 : 15;
    }

    public void update() {
        var level = Minecraft.getInstance().level;

        if (level == null) {
            return;
        }

        var registry = BlockLightType.Subtle.registry;
        var grid = SubtleLightAtlas.Grid.INSTANCE;
        grid.clear();

        for (int i = 0; i < SubtleLightStorage.NEIGHBORS; i++) {
            SectionPos neighbor = SubtleLightStorage.neighbor(pos, i);

            if (!SubtleLightStorage.isEmitter(neighbor)) {
                continue;
            }

            var chunk = level.getChunk(neighbor.x(), neighbor.z());
            int yIndex = chunk.getSectionIndexFromSectionY(neighbor.y());

            if (yIndex < 0 || yIndex >= chunk.getSections().length) {
                continue;
            }

            var blocks = chunk.getSection(yIndex);
            int offsetX = neighbor.x() - pos.x();
            int offsetY = neighbor.y() - pos.y();
            int offsetZ = neighbor.z() - pos.z();

            for (int y = firstBlock(offsetY); y <= lastBlock(offsetY); y++) {
                for (int z = firstBlock(offsetZ); z <= lastBlock(offsetZ); z++) {
                    for (int x = firstBlock(offsetX); x <= lastBlock(offsetX); x++) {
                        var info = registry.get(blocks.getBlockState(x, y, z));

                        if (info != null) {
                            grid.add(x + offsetX * 16 + 1, y + offsetY * 16 + 1, z + offsetZ * 16 + 1, info.color(), info.flicker());
                        }
                    }
                }
            }
        }

        if (grid.isEmpty()) {
            freeTile();
        } else {
            if (tile == null) {
                tile = SubtleLightAtlas.INSTANCE.allocate();
            }

            grid.upload(tile);
        }

        updateDirty = false;
        numUpdates++;
    }

    public boolean render(RenderPass pass, LightFrame frame, boolean translucent) {
        DrawList draws = translucent ? translucentDraws : solidDraws;

        if (tile == null || draws == null || drawsSection == null) {
            return false;
        }

        var region = drawsSection.getRegion();
        var resources = region == null ? null : region.getResources();

        if (resources == null) {
            return false;
        }

        PushConstants.INSTANCE.begin()
                .vec4(
                        region.getOriginX() - frame.camera.intX,
                        region.getOriginY() - frame.camera.intY,
                        region.getOriginZ() - frame.camera.intZ,
                        VibrancySettings.subtleLightBrightness
                )
                .vec4(tile.getX(), tile.getY(), frame.ageOf(region), region.getId())
                .vec4(
                        // only for a pattern, so it doesn't matter where it starts over
                        Math.floorMod(region.getOriginX(), 1024),
                        Math.floorMod(region.getOriginZ(), 1024),
                        (frame.gameTime % 24000L + frame.partialTick) / 20f,
                        VibrancySettings.flickerStrength
                )
                .push(pass);
        pass.setVertexBuffer(0, resources.getGeometryBuffer().slice());
        draws.draw(pass);

        return true;
    }
}
