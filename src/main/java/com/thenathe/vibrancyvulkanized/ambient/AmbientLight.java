package com.thenathe.vibrancyvulkanized.ambient;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.thenathe.vibrancyvulkanized.GlobalIllumination;
import com.thenathe.vibrancyvulkanized.VanillaLightMode;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.render.LightFrame;
import com.thenathe.vibrancyvulkanized.rt.LightSources;
import com.thenathe.vibrancyvulkanized.rt.RayTracing;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.caffeinemc.mods.sodium.client.render.chunk.LocalSectionIndex;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.util.LightCoordsUtil;
import net.typho.vibrancy.BlockLightType;
import net.typho.vibrancy.SkyLight;
import org.joml.Vector3f;
import org.slf4j.Logger;

/**
 * Smooth vanilla light and global illumination. Both come from a volume around the camera with one value per block, which
 * the terrain shader reads for every pixel, see {@link AmbientTerrain}. While both are off none of this exists.
 *
 * <p>Everything here runs on the render thread. The light itself is worked out by an {@link AmbientWorker}.
 */
public final class AmbientLight {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Sections around the camera's own that are lit. One more is known, as light comes from next to them. */
    private static final int RADIUS = 7;
    private static final int RADIUS_Y = 5;

    /** Blocks from the camera at which each effect has faded out. */
    private static final float LEVELS_END = RADIUS * 16.0F;
    private static final float BOUNCE_END = RADIUS * 16.0F;
    private static final float FADE_LENGTH = 16.0F;
    /** Bounced light is weak next to the game's own. This makes up for that. */
    static final float BOUNCE_GAIN = 4.5F;

    /**
     * What the sun adds is small only because the game already draws lit ground at full brightness, but that brightness
     * bounces as well. At night the game draws it darker, which is taken into account.
     */
    private static final float SUN_GAIN = 8.0F;

    private static final long SNAPSHOT_NANOSECONDS = 700_000L;
    /** How often chunks that haven't arrived yet are looked for. */
    private static final long SEARCH_NANOSECONDS = 50_000_000L;
    private static final int UPLOADS_PER_FRAME = 24;
    private static final int MAX_BROUGHT_BACK = 128;
    private static final float FADE_IN_SECONDS = 0.3F;

    /** The sun has to turn by this much, or change its brightness by {@link #SUN_CHANGE}, before its light is worked out again. */
    private static final float SUN_ANGLE_COSINE = 0.9962F; // 5 degrees
    private static final float SUN_CHANGE = 0.06F;
    private static final long SUN_CHANGE_NANOSECONDS = 250_000_000L;

    /** Contents of a tile for a part that a section has no light for. */
    private static final byte[] NOTHING = new byte[AmbientTile.BYTES];

    private static final class Section {
        final SectionPos pos;
        boolean isKnown;
        boolean isWanted;
        int tile = -1;
        float strength;
        byte[] levels;
        byte[] bounce;
        /** There was no tile for it. Its light has to be worked out again once there is. */
        boolean isLeftOut;

        Section(SectionPos pos) {
            this.pos = pos;
        }

        void forgetLight() {
            levels = null;
            bounce = null;
        }
    }

    /** Belongs to one worker and is only used on its thread, but for its creation. */
    private static final class Unpacker {
        private BlockKindReader reader;

        void unpack(AmbientSolver solver, long key, SectionSnapshot snapshot) {
            if (reader == null) {
                reader = new BlockKindReader(solver.kinds);
            }

            solver.put(key, snapshot.unpack(reader));
        }
    }

    private static ClientLevel level;
    private static AmbientWorker worker;
    private static Unpacker unpacker;
    private static AmbientAtlas atlas;
    private static final Long2ObjectOpenHashMap<Section> SECTIONS = new Long2ObjectOpenHashMap<>();
    private static final LongOpenHashSet DIRTY = new LongOpenHashSet();
    /** Sections that aren't known yet, nearest first, of which those before {@link #nextMissing} were tried. */
    private static List<Section> missing = List.of();
    private static int nextMissing;
    private static long lastSearch;
    private static SectionPos center;
    private static AmbientOptions options;
    // the light data that the worker was started with
    private static Object raytracedLights;
    private static Object subtleLights;
    private static boolean hasFailed;
    private static long lastFrame;
    private static long sunChangeStart;

    // what the terrain is drawn with in this frame
    private static boolean isSmooth;
    private static boolean hasBounce;

    // debug info
    private static long uploads;

    /** What the last look into a tile found. */
    private static final float[] SAMPLED = new float[3];

    private AmbientLight() {
    }

    /** Whether terrain is drawn with smooth vanilla light in this frame. */
    public static boolean isSmooth() {
        return isSmooth;
    }

    /** Whether terrain is drawn with bounced light in this frame. */
    public static boolean hasBounce() {
        return hasBounce;
    }

    /** Whether rays have a say in the bounced light. */
    static boolean isTraced() {
        return hasBounce && TracedIllumination.light() != null;
    }

    /** Whether everything is worked out and shown at full strength. */
    public static boolean isSettled() {
        if (worker == null || !worker.isIdle() || !DIRTY.isEmpty() || nextMissing < missing.size()) {
            return false;
        }

        for (Section section : SECTIONS.values()) {
            if (section.tile >= 0 && section.strength < 1.0F) {
                return false;
            }
        }

        return true;
    }

    /** Numbers for the debug screen and for tests. */
    public static String describe() {
        if (worker == null || atlas == null) {
            return "off";
        }

        double average = worker.solved() == 0 ? 0.0 : worker.solveNanoseconds() / 1e6 / worker.solved();
        return "sections=" + SECTIONS.size() + " tiles=" + atlas.usedTiles() + "/" + AmbientAtlas.TILES + " textures=" + atlas.bytes() / 1024 + " KB "
                + "solved=" + worker.solved() + " average=" + String.format("%.2f", average) + " ms uploads=" + uploads;
    }

    /** For everything that happens outside of render passes. */
    public static void prepare(LightFrame frame, RenderSectionManager manager) {
        ClientLevel currentLevel = Minecraft.getInstance().level;
        boolean wantsSmooth = VibrancySettings.vanillaLight == VanillaLightMode.SMOOTH;
        boolean wantsBounce = VibrancySettings.globalIllumination != GlobalIllumination.OFF;

        if (wantsSmooth || wantsBounce) {
            TerrainShader.reportOwner();
        }

        if (currentLevel == null || (!wantsSmooth && !wantsBounce) || hasFailed || AmbientTerrain.isUnavailable()) {
            stop();
            return;
        }

        // light files were loaded again
        if (level != currentLevel || raytracedLights != BlockLightType.Raytraced.registry || subtleLights != BlockLightType.Subtle.registry) {
            stop();
        }

        level = currentLevel;
        raytracedLights = BlockLightType.Raytraced.registry;
        subtleLights = BlockLightType.Subtle.registry;

        if (worker == null) {
            worker = new AmbientWorker(level.getMinSectionY(), level.getMaxSectionY());
            unpacker = new Unpacker();
        }

        Throwable failure = worker.failure();

        if (failure != null) {
            LOGGER.error("(Vibrancy) Smooth vanilla light and global illumination are off until the game is restarted: {}", failure.toString());
            hasFailed = true;
            stop();
            return;
        }

        if (atlas == null) {
            atlas = new AmbientAtlas();
        }

        atlas.setUsed(wantsSmooth, wantsBounce);

        updateOptions(wantsSmooth, wantsBounce);
        updateCenter(SectionPos.of(frame.camera.intX >> 4, frame.camera.intY >> 4, frame.camera.intZ >> 4));
        markVisible(manager);

        if (VibrancySettings.globalIllumination == GlobalIllumination.RAY_TRACED) {
            var sources = new LightSources(options.sun(), options.lightBrightness(), options.glowBrightness());
            TracedIllumination.update(frame, sources, AmbientLight::isWanted);
        } else {
            TracedIllumination.stop();
        }

        takeSnapshots();
        takeResults();
        fadeIn();
        atlas.uploadTable();

        TracedIllumination.Light traced = TracedIllumination.light();
        atlas.writeUniforms(
                traced == null ? 0L : traced.table(),
                Math.floorMod(frame.camera.intX, AmbientAtlas.TABLE_WIDTH * 16),
                Math.floorMod(frame.camera.intY, AmbientAtlas.TABLE_HEIGHT * 16),
                Math.floorMod(frame.camera.intZ, AmbientAtlas.TABLE_WIDTH * 16),
                VibrancySettings.globalIlluminationStrength * AmbientSolver.MAX_BOUNCE * BOUNCE_GAIN,
                LEVELS_END,
                BOUNCE_END,
                1.0F / FADE_LENGTH,
                0.0F
        );

        isSmooth = wantsSmooth;
        hasBounce = wantsBounce;
    }

    private static boolean isWanted(long key) {
        Section section = SECTIONS.get(key);
        return section != null && section.isWanted;
    }

    private static void updateOptions(boolean smooth, boolean bounce) {
        var newOptions = new AmbientOptions(
                smooth,
                bounce,
                VibrancySettings.raytracedLightsEnabled ? VibrancySettings.raytracedLightBrightness : 0.0F,
                VibrancySettings.subtleLightsEnabled ? VibrancySettings.subtleLightBrightness : 0.0F,
                bounce ? currentSun() : null
        );

        if (newOptions.equals(options)) {
            return;
        }

        AmbientOptions old = options;
        options = newOptions;

        // the texture of a part that was off is new and has nothing in it
        boolean isPartNew = old != null && ((smooth && !old.smooth()) || (bounce && !old.bounce()));

        for (Section section : SECTIONS.values()) {
            // only a new part makes the worker send light again, without one the tiles have to stay
            if (isPartNew) {
                freeTile(section);
            }

            if (!smooth) {
                section.levels = null;
            }

            if (!bounce) {
                section.bounce = null;
            }
        }

        worker.submit(solver -> solver.setOptions(newOptions));
    }

    /** The last one that was used, unless it has changed enough to be seen. Null while there is no light from the sky. */
    private static VoxelSun currentSun() {
        // an End flash is over before its light could be worked out
        if (!SkyLight.INSTANCE.isRendered() || level.dimensionType().hasEndFlashes()) {
            return null;
        }

        VoxelSun old = options == null ? null : options.sun();

        float skyBrightness = Minecraft.getInstance().gameRenderer.gameRenderState().lightmapRenderState.skyFactor;
        Vector3f direction = SkyLight.INSTANCE.getLightDirection();
        Vector3f color = new Vector3f(SkyLight.INSTANCE.getLightColor()).mul(SUN_GAIN * skyBrightness);

        if (old != null) {
            float cosine = old.x() * direction.x + old.y() * direction.y + old.z() * direction.z;
            float change = Math.max(
                    Math.abs(old.red() - color.x),
                    Math.max(Math.abs(old.green() - color.y), Math.abs(old.blue() - color.z))
            );

            if (cosine >= SUN_ANGLE_COSINE && change <= Math.max(old.red(), Math.max(old.green(), old.blue())) * SUN_CHANGE) {
                sunChangeStart = 0L;
                return old;
            }

            // lightning is over before its light could be worked out as well
            if (sunChangeStart == 0L) {
                sunChangeStart = System.nanoTime();
            }

            if (System.nanoTime() - sunChangeStart < SUN_CHANGE_NANOSECONDS) {
                return old;
            }

            sunChangeStart = 0L;
        }

        var sun = new VoxelSun(direction.x, direction.y, direction.z, color.x, color.y, color.z);
        return sun.isDark() ? null : sun;
    }

    private static boolean isInRange(SectionPos pos, int margin) {
        return Math.abs(pos.x() - center.x()) <= RADIUS + margin
                && Math.abs(pos.y() - center.y()) <= RADIUS_Y + margin
                && Math.abs(pos.z() - center.z()) <= RADIUS + margin;
    }

    private static void updateCenter(SectionPos newCenter) {
        if (newCenter.equals(center)) {
            return;
        }

        center = newCenter;
        long centerKey = newCenter.asLong();
        worker.submit(solver -> solver.setCenter(centerKey));

        SECTIONS.values().removeIf(section -> {
            // places in the table have to be free before another section gets there
            if (!isInRange(section.pos, 0) && section.tile >= 0) {
                leaveOut(section);
            }

            if (isInRange(section.pos, 1)) {
                return false;
            }

            long key = section.pos.asLong();
            worker.submit(solver -> solver.remove(key));
            return true;
        });

        for (int x = -RADIUS - 1; x <= RADIUS + 1; x++) {
            for (int z = -RADIUS - 1; z <= RADIUS + 1; z++) {
                for (int y = -RADIUS_Y - 1; y <= RADIUS_Y + 1; y++) {
                    int sectionY = center.y() + y;

                    if (sectionY >= level.getMinSectionY() && sectionY <= level.getMaxSectionY()) {
                        SectionPos pos = center.offset(x, y, z);

                        if (!SECTIONS.containsKey(pos.asLong())) {
                            SECTIONS.put(pos.asLong(), new Section(pos));
                        }
                    }
                }
            }
        }

        findMissing();
        bringBack();
    }

    /** Gives sections without a tile another chance, if they are closer now than some that have one. */
    private static void bringBack() {
        double worst = Double.MAX_VALUE;

        if (atlas.usedTiles() >= AmbientAtlas.TILES) {
            Section last = lastWithTile();

            if (last == null) {
                return;
            }

            worst = rank(last);
        }

        var closer = new ArrayList<Section>();

        for (Section section : SECTIONS.values()) {
            if (section.isLeftOut && isInRange(section.pos, 0) && rank(section) < worst) {
                closer.add(section);
            }
        }

        if (closer.isEmpty()) {
            return;
        }

        closer.sort(Comparator.comparingDouble(AmbientLight::rank));
        long[] keys = closer.stream().limit(MAX_BROUGHT_BACK).mapToLong(section -> section.pos.asLong()).toArray();

        worker.submit(solver -> {
            for (long key : keys) {
                solver.redo(key);
            }
        });
    }

    /** Tiles go to the sections with the lowest. */
    private static double rank(Section section) {
        return section.pos.distSqr(center) + (section.isWanted ? 0.0 : 1000.0);
    }

    /** The one that needs its tile the least, null if none has one. */
    private static Section lastWithTile() {
        Section last = null;
        double lastRank = 0.0;

        for (Section section : SECTIONS.values()) {
            if (section.tile >= 0) {
                double rank = rank(section);

                if (last == null || rank > lastRank) {
                    last = section;
                    lastRank = rank;
                }
            }
        }

        return last;
    }

    private static void findMissing() {
        var found = new ArrayList<Section>();

        for (Section section : SECTIONS.values()) {
            if (!section.isKnown) {
                found.add(section);
            }
        }

        found.sort(Comparator.comparingDouble(section -> section.pos.distSqr(center)));
        missing = found;
        nextMissing = 0;
    }

    /** What is on screen goes first. */
    private static void markVisible(RenderSectionManager manager) {
        var found = new LongOpenHashSet();
        boolean hasLeftOut = markVisible(manager, false, found);
        hasLeftOut |= markVisible(manager, true, found);

        if (!found.isEmpty()) {
            worker.submit(solver -> found.forEach((long key) -> solver.setWanted(key)));

            if (hasLeftOut) {
                bringBack();
            }
        }
    }

    /** Adds the sections that weren't on screen before to {@code found}. Returns whether one of them has no tile. */
    private static boolean markVisible(RenderSectionManager manager, boolean translucent, LongOpenHashSet found) {
        boolean hasLeftOut = false;

        for (var lists = manager.getRenderLists().iterator(translucent); lists.hasNext(); ) {
            var list = lists.next();
            var region = list.getRegion();
            var indices = list.sectionsWithGeometryIterator(translucent);

            if (indices == null) {
                continue;
            }

            while (indices.hasNext()) {
                int index = indices.nextByteAsInt();
                Section section = SECTIONS.get(SectionPos.asLong(
                        region.getChunkX() + LocalSectionIndex.unpackX(index),
                        region.getChunkY() + LocalSectionIndex.unpackY(index),
                        region.getChunkZ() + LocalSectionIndex.unpackZ(index)
                ));

                if (section != null && !section.isWanted && section.isKnown) {
                    section.isWanted = true;
                    found.add(section.pos.asLong());
                    hasLeftOut |= section.isLeftOut;
                }
            }
        }

        return hasLeftOut;
    }

    /** Called whenever something in a section looks different, which includes its light. */
    public static void sectionChanged(int x, int y, int z) {
        RayTracing.INSTANCE.sectionChanged(x, y, z);

        if (worker != null) {
            Section section = SECTIONS.get(SectionPos.asLong(x, y, z));

            if (section != null && section.isKnown) {
                DIRTY.add(section.pos.asLong());
            }
        }
    }

    private static void takeSnapshots() {
        long end = System.nanoTime() + SNAPSHOT_NANOSECONDS;

        // changes all at once, or the light of one would be worked out without the other
        if (!DIRTY.isEmpty()) {
            for (var keys = DIRTY.iterator(); keys.hasNext(); ) {
                Section section = SECTIONS.get(keys.nextLong());

                if (section != null) {
                    takeSnapshot(section);
                }
            }

            DIRTY.clear();
        }

        boolean hasSkipped = false;

        while (nextMissing < missing.size() && System.nanoTime() < end) {
            Section section = missing.get(nextMissing++);

            if (!section.isKnown && !takeSnapshot(section)) {
                hasSkipped = true;
            }
        }

        if (nextMissing >= missing.size() && (hasSkipped || isAnyMissing())) {
            // not by the game's time, which can be stopped
            if (System.nanoTime() - lastSearch > SEARCH_NANOSECONDS) {
                lastSearch = System.nanoTime();
                findMissing();
            }
        }
    }

    private static boolean isAnyMissing() {
        for (Section section : missing) {
            if (!section.isKnown) {
                return true;
            }
        }

        return false;
    }

    /** Returns false if its chunk isn't there. */
    private static boolean takeSnapshot(Section section) {
        if (!level.getChunkSource().hasChunk(section.pos.x(), section.pos.z())) {
            return false;
        }

        long key = section.pos.asLong();
        SectionSnapshot snapshot = SectionSnapshot.take(level, section.pos);
        Unpacker unpacker = AmbientLight.unpacker;
        section.isKnown = true;
        worker.submit(solver -> unpacker.unpack(solver, key, snapshot));
        return true;
    }

    private static void takeResults() {
        for (int i = 0; i < UPLOADS_PER_FRAME; i++) {
            AmbientResult result = worker.takeResult();

            if (result == null) {
                return;
            }

            Section section = SECTIONS.get(result.section());

            if (section != null) {
                takeResult(section, result);
            }
        }
    }

    private static void takeResult(Section section, AmbientResult result) {
        boolean isComplete = (result.levels() != null || !options.smooth()) && (result.bounce() != null || !options.bounce());

        if (!isInRange(section.pos, 0) || (!isComplete && section.isLeftOut)) {
            return;
        }

        if (options.smooth() && result.levels() != null) {
            section.levels = result.levels();
        }

        if (options.bounce() && result.bounce() != null) {
            section.bounce = result.bounce();
        }

        if (section.tile >= 0) {
            upload(section, result.levels(), result.bounce());
            return;
        }

        section.tile = allocateTile(section);
        section.strength = 0.0F;
        section.isLeftOut = section.tile < 0;

        if (section.isLeftOut) {
            section.forgetLight();
        } else {
            upload(section, section.levels == null ? NOTHING : section.levels, section.bounce == null ? NOTHING : section.bounce);
        }
    }

    /** Leaves alone what is null. */
    private static void upload(Section section, byte[] levels, byte[] bounce) {
        if (levels != null) {
            atlas.writeLevels(section.tile, levels);
        }

        if (bounce != null) {
            atlas.writeBounce(section.tile, bounce);
        }

        uploads++;
    }

    /** Takes the tile of a section further away if all are in use. Returns -1 if there is none. */
    private static int allocateTile(Section section) {
        int tile = atlas.allocate();

        if (tile >= 0) {
            return tile;
        }

        Section last = lastWithTile();

        if (last == null || rank(last) <= rank(section)) {
            return -1;
        }

        leaveOut(last);
        return atlas.allocate();
    }

    private static void leaveOut(Section section) {
        freeTile(section);
        section.forgetLight();
        section.isLeftOut = true;
    }

    private static void freeTile(Section section) {
        if (section.tile >= 0) {
            atlas.free(section.tile);
            atlas.setEntry(AmbientAtlas.tableIndex(section.pos.x(), section.pos.y(), section.pos.z()), -1, 0.0F);
            section.tile = -1;
            section.strength = 0.0F;
        }
    }

    /** New sections fade in instead of popping up. Changes to them show at once. */
    private static void fadeIn() {
        long now = System.nanoTime();
        float step = Math.min((now - lastFrame) / 1e9F, 0.1F) / FADE_IN_SECONDS;
        lastFrame = now;

        for (Section section : SECTIONS.values()) {
            if (section.tile >= 0 && section.strength < 1.0F) {
                section.strength = Math.min(section.strength + step, 1.0F);
                atlas.setEntry(AmbientAtlas.tableIndex(section.pos.x(), section.pos.y(), section.pos.z()), section.tile, section.strength);
            }
        }
    }

    static void bind(RenderPass pass) {
        if (atlas == null) {
            return;
        }

        var nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        var linear = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);

        pass.setUniform("u_Ambient", atlas.uniforms().slice());
        pass.setUniform("u_AmbientTable", atlas.tableView(), nearest);

        if (atlas.levelsView() != null) {
            pass.setUniform("u_AmbientLevels", atlas.levelsView(), linear);
        }

        if (atlas.bounceView() != null) {
            pass.setUniform("u_AmbientBounce", atlas.bounceView(), linear);
        }

        if (isTraced()) {
            pass.setUniform("u_TracedLight", TracedIllumination.light().texture(), linear);
        }
    }

    /** {@link #lightCoords(double, double, double, int, float)} with all of the bounced light. */
    public static int lightCoords(double x, double y, double z, int coords) {
        return lightCoords(x, y, z, coords, 1.0F);
    }

    /**
     * The light coordinates of something that isn't terrain, from the same volume. {@code coords} is what the game gives it,
     * which is kept where nothing is known. Bounced light has no colour here, it only makes things brighter.
     * {@code bounceShare} is how much of it to add.
     */
    public static int lightCoords(double x, double y, double z, int coords, float bounceShare) {
        if (!isSmooth && !hasBounce) {
            return coords;
        }

        Section section = SECTIONS.get(SectionPos.asLong(
                SectionPos.blockToSectionCoord(x),
                SectionPos.blockToSectionCoord(y),
                SectionPos.blockToSectionCoord(z)
        ));

        if (section == null) {
            return coords;
        }

        float localX = (float) (x - section.pos.minBlockX());
        float localY = (float) (y - section.pos.minBlockY());
        float localZ = (float) (z - section.pos.minBlockZ());
        float block = LightCoordsUtil.smoothBlock(coords);
        float sky = LightCoordsUtil.smoothSky(coords);

        // at full strength things light themselves
        if (isSmooth && block < 240.0F && section.levels != null) {
            float weight = AmbientSampler.sample(section.levels, localX, localY, localZ, SAMPLED);

            if (weight > 0.05F) {
                block += (AmbientSampler.shapeBlockLevel(SAMPLED[0]) * 240.0F - block) * section.strength;
                sky += (SAMPLED[1] * 240.0F - sky) * section.strength;
            }
        }

        if (hasBounce && section.bounce != null && AmbientSampler.sampleNearSurface(section.bounce, localX, localY, localZ, SAMPLED)) {
            float brightness = (SAMPLED[0] * 0.3F + SAMPLED[1] * 0.59F + SAMPLED[2] * 0.11F)
                    * AmbientSolver.MAX_BOUNCE * BOUNCE_GAIN * VibrancySettings.globalIlluminationStrength * section.strength * bounceShare;
            block = AmbientSampler.addBrightness(block / 240.0F, brightness) * 240.0F;
        }

        return LightCoordsUtil.smoothPack(Math.clamp(Math.round(block), 0, 240), Math.clamp(Math.round(sky), 0, 240));
    }

    /** Goes back to how the game draws everything. */
    public static void stop() {
        isSmooth = false;
        hasBounce = false;
        TracedIllumination.stop();

        if (worker == null && atlas == null) {
            return;
        }

        if (worker != null) {
            worker.close();
            worker = null;
        }

        if (atlas != null) {
            atlas.close();
            atlas = null;
        }

        SECTIONS.clear();
        DIRTY.clear();
        missing = List.of();
        nextMissing = 0;
        center = null;
        options = null;
        level = null;
        raytracedLights = null;
        subtleLights = null;
    }
}
