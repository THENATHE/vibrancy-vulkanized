package net.typho.vibrancy.storage;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.thenathe.vibrancyvulkanized.render.BlockLightRenderer;
import com.thenathe.vibrancyvulkanized.render.LightFrame;
import com.thenathe.vibrancyvulkanized.render.LightPipelines;
import com.thenathe.vibrancyvulkanized.render.QuadIndices;
import com.thenathe.vibrancyvulkanized.render.SubtleLightAtlas;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.minecraft.core.SectionPos;

/** All sections that subtle lights shine into: the ones that have any, and the ones next to those. */
public final class SubtleLightStorage {
    /** Sections updated per frame, nearest first. */
    private static final int UPDATES_PER_FRAME = 16;

    /** How many sections {@link #neighbor} counts through. */
    public static final int NEIGHBORS = 27;

    private static final LongOpenHashSet emitters = new LongOpenHashSet();
    public static final Long2ObjectOpenHashMap<SubtleLightSection> sections = new Long2ObjectOpenHashMap<>();

    private static int rendered;
    private static int updated;

    private static List<SubtleLightSection> visible = List.of();

    private SubtleLightStorage() {
    }

    public static int getRendered() {
        return rendered;
    }

    public static int getUpdated() {
        return updated;
    }

    public static void setHasLights(SectionPos pos, boolean hasLights) {
        boolean changed = hasLights ? emitters.add(pos.asLong()) : emitters.remove(pos.asLong());

        // what kind of lights and where they are can change as well
        if (changed || hasLights) {
            updateAround(pos);
        } else if (!sections.containsKey(pos.asLong()) && hasEmitterAround(pos)) {
            // it was unloaded and came back, while the section with the lights stayed
            sections.put(pos.asLong(), new SubtleLightSection(pos));
        }
    }

    public static void onSectionRemoved(SectionPos pos) {
        if (emitters.remove(pos.asLong())) {
            updateAround(pos);
        }

        remove(pos.asLong());
    }

    public static void onRegionRemoved(RenderRegion region) {
        // sections next to the region can belong to none, so nothing else would remove them
        for (long pos : emitters.toLongArray()) {
            if (isInRegion(pos, region)) {
                onSectionRemoved(SectionPos.of(pos));
            }
        }

        sections.values().removeIf(section -> {
            boolean isRemoved = isInRegion(section.pos.asLong(), region);

            if (isRemoved) {
                section.close();
            }

            return isRemoved;
        });
    }

    private static boolean isInRegion(long pos, RenderRegion region) {
        int x = SectionPos.x(pos) - region.getChunkX();
        int y = SectionPos.y(pos) - region.getChunkY();
        int z = SectionPos.z(pos) - region.getChunkZ();

        return x >= 0 && x < RenderRegion.REGION_WIDTH && y >= 0 && y < RenderRegion.REGION_HEIGHT && z >= 0 && z < RenderRegion.REGION_LENGTH;
    }

    private static void updateAround(SectionPos pos) {
        for (int i = 0; i < NEIGHBORS; i++) {
            SectionPos neighbor = neighbor(pos, i);

            if (hasEmitterAround(neighbor)) {
                sections.computeIfAbsent(neighbor.asLong(), key -> new SubtleLightSection(neighbor)).updateDirty = true;
            } else {
                remove(neighbor.asLong());
            }
        }
    }

    private static void remove(long pos) {
        SubtleLightSection section = sections.remove(pos);

        if (section != null) {
            section.close();
        }
    }

    private static boolean hasEmitterAround(SectionPos pos) {
        for (int i = 0; i < NEIGHBORS; i++) {
            if (isEmitter(neighbor(pos, i))) {
                return true;
            }
        }

        return false;
    }

    public static boolean isEmitter(SectionPos pos) {
        return emitters.contains(pos.asLong());
    }

    /** One of the {@link #NEIGHBORS} sections around {@code pos}, which include {@code pos} itself. */
    public static SectionPos neighbor(SectionPos pos, int index) {
        return pos.offset(index / 9 - 1, index / 3 % 3 - 1, index % 3 - 1);
    }

    /** Forgets what was on screen, which would keep the level that was left in memory. */
    public static void stop() {
        visible = List.of();
    }

    public static void prepare(LightFrame frame) {
        updated = 0;

        var onScreen = new ArrayList<SubtleLightSection>();
        var dirty = new ArrayList<SubtleLightSection>();

        for (SubtleLightSection section : sections.values()) {
            if (section.isVisible(frame.viewport)) {
                onScreen.add(section);

                if (section.updateDirty) {
                    dirty.add(section);
                }
            }
        }

        dirty.sort(Comparator.comparingDouble(section -> section.distanceSquared(frame.camera)));

        for (SubtleLightSection section : dirty.subList(0, Math.min(dirty.size(), UPDATES_PER_FRAME))) {
            section.update();
            updated++;
        }

        onScreen.removeIf(section -> section.getTile() == null);
        visible = onScreen;
        visible.forEach(SubtleLightSection::prepareDraws);
    }

    public static void render(RenderPass pass, LightFrame frame, boolean translucent) {
        if (!translucent) {
            rendered = 0;
        }

        if (visible.isEmpty() || !LightPipelines.INSTANCE.use(pass, LightPipelines.INSTANCE.subtleLight(translucent))) {
            return;
        }

        BlockLightRenderer.INSTANCE.bindTerrainTextures(pass);
        QuadIndices.INSTANCE.bind(pass);
        SubtleLightAtlas.Page page = null;

        for (SubtleLightSection section : visible) {
            SubtleLightAtlas.Tile tile = section.getTile();

            if (tile == null) {
                continue;
            }

            if (tile.page != page) {
                page = tile.page;
                pass.setUniform("u_LightTex", page.getView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            }

            if (section.render(pass, frame, translucent) && !translucent) {
                rendered++;
            }
        }
    }
}
