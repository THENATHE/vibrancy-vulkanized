package com.thenathe.vibrancyvulkanized.rt;

import com.thenathe.vibrancyvulkanized.ambient.VoxelSun;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.function.LongPredicate;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkCommandBuffer;

/**
 * Keeps the light that bounces onto every surface around the camera, see {@link SectionSurfaces}. Each surface has a page of
 * {@link SurfaceTracer#PAGE_SIZE} x {@link SurfaceTracer#PAGE_SIZE} texels, which rays fill in once and which then stays as
 * it is until something near it changes. This class knows what has to be worked out and in which order,
 * {@link SurfaceTracer} does it.
 *
 * <p>Sections go through the stages from {@link #LIGHT} to {@link #DONE}. Each one only needs what sections next to it did in
 * the stages before, and waits for that. So the result is the same whatever comes first, and there are no seams between
 * sections.
 *
 * <p>{@link RayPace} limits the time that rays take in a frame. A larger scene or more changes take longer, but never cost
 * more per frame.
 */
final class TracedSurfaces implements AutoCloseable {
    /** Sections around the camera's own whose surfaces are lit. One more is in the structure, for rays to end in. */
    static final int RADIUS = 4;
    static final int RADIUS_Y = 2;

    /** Sections along x and z, and along y, before places in the table repeat. The same as in ambient_volume.glsl. */
    private static final int TABLE_WIDTH = 16;
    private static final int TABLE_HEIGHT = 12;
    private static final int TABLE_ENTRY_BYTES = 16;
    private static final int TABLE_BYTES = TABLE_WIDTH * TABLE_WIDTH * TABLE_HEIGHT * TABLE_ENTRY_BYTES;
    /** A number of blocks after which places repeat along every axis. */
    static final int TABLE_PERIOD = TABLE_WIDTH * TABLE_HEIGHT / 4 * 16;

    /** Surfaces of new blocks that are done at once, no matter how many rays there are left. */
    private static final int MAX_FRESH_PER_FRAME = 192;
    private static final int SKY_CHECKS_PER_FRAME = 8;

    /** Times that light is passed on between surfaces before what gets to each texel is worked out. */
    static final int BOUNCES = 2;
    /** Times that rays are sent from every texel, each time in other directions. */
    static final int ROUNDS = 12;

    /** How brightly lamps and the sun shine on surfaces. */
    static final int LIGHT = 0;
    /** The first of {@link #BOUNCES}. */
    static final int BOUNCE = LIGHT + 1;
    /** The first of {@link #ROUNDS}. After it there is something to show. */
    static final int GATHER = BOUNCE + BOUNCES;
    static final int FILTER = GATHER + ROUNDS;
    static final int DONE = FILTER + 1;

    /** While light changes slowly, the first new result is mixed with the old one. */
    private static final float FADE_WEIGHT = 0.5F;
    /** The sun has to turn by less than this, and change its colour by less than that part, for it to be slow. */
    private static final float SLOW_SUN_COSINE = 0.94F;
    private static final float SLOW_SUN_CHANGE = 0.25F;

    private static final float FADE_IN_SECONDS = 0.3F;
    /** Changes that follow each other this quickly are one, such as those of a door or an explosion. */
    private static final long BURST_NANOSECONDS = 200_000_000L;
    /** Blocks from the camera up to which a change has to show at once. */
    private static final double URGENT_DISTANCE = 24;
    private static final int MAX_LAMPS = 64;
    /** How far away, in blocks, something can still shade a section from the sun. */
    private static final int SUN_REACH = 72;
    /** A section and all that touch it. */
    private static final int NEIGHBORS = 27;

    private static final class Section {
        final long key;
        final SectionPos pos;
        SectionSurfaces data = SectionSurfaces.EMPTY;
        DeviceMemory.@Nullable Buffer buffer;

        int stage = LIGHT;
        /** The next surface in this stage. */
        int next;
        boolean isFading;

        boolean isShown;
        float strength;
        /** Whether everything is there that rays from this section could hit. Without it light would shine through walls. */
        boolean isReady;
        /** Only sections close enough to be lit have pages. */
        boolean hasPages;
        boolean isUploadDue;
        /** Whether some sections next to it were too far away to be lit when this one was. */
        boolean isAtBorder;
        boolean isSkyDue;
        /** Where the last change was that this section has to follow, for the order of work. */
        @Nullable BoundingBox change;
        /** When it last had a result and had to start over. */
        long restartTime;

        Section(long key) {
            this.key = key;
            this.pos = SectionPos.of(key);
        }

        boolean isDone() {
            return stage == DONE;
        }

        boolean hasResult() {
            return stage > GATHER;
        }

        long address() {
            return buffer == null ? 0L : buffer.address;
        }

        void releaseBuffer() {
            if (buffer != null) {
                buffer.release();
            }
        }
    }

    /** Changes of blocks in a section that the light doesn't follow yet. */
    private record Change(BoundingBox blocks, boolean haveLampsChanged) {
    }

    /** A surface that has just got its page, by its place in the section. */
    private record FreshSurface(Section section, int index) {
    }

    private final DeviceMemory memory;
    private final Long2ObjectOpenHashMap<Section> sections = new Long2ObjectOpenHashMap<>();
    private final IntArrayList freePages = new IntArrayList(SurfaceTracer.PAGES);
    private final List<FreshSurface> fresh = new ArrayList<>();
    private final Long2ObjectOpenHashMap<Change> changes = new Long2ObjectOpenHashMap<>();
    private @Nullable LightSources sources;

    private final DeviceMemory.Buffer table;
    private boolean isTableDirty = true;
    private long lastBuildVersion = -1;
    private @Nullable SectionPos lastCamera;
    private long lastFrame;
    private float frameSeconds;

    private int raysLastFrame;
    private long raysTraced;

    TracedSurfaces(DeviceMemory memory) {
        this.memory = memory;
        for (int page = SurfaceTracer.PAGES - 1; page >= 0; page--) {
            freePages.add(page);
        }
        table = memory.deviceLocal(TABLE_BYTES, DeviceMemory.STORAGE | DeviceCopies.TARGET);
        lastFrame = System.nanoTime();
    }

    static int tableIndex(int x, int y, int z) {
        return (Math.floorMod(y, TABLE_HEIGHT) * TABLE_WIDTH + Math.floorMod(z, TABLE_WIDTH)) * TABLE_WIDTH + Math.floorMod(x, TABLE_WIDTH);
    }

    /** What sections next to one have to be done with before it can go through {@code stage}. */
    static int requiredStage(int stage) {
        return stage > GATHER && stage < FILTER ? GATHER : stage;
    }

    static boolean isSlowChange(@Nullable VoxelSun before, @Nullable VoxelSun after) {
        if (before == null || after == null) {
            return false;
        }
        float cosine = before.getX() * after.getX() + before.getY() * after.getY() + before.getZ() * after.getZ();
        float change = max(Math.abs(before.getRed() - after.getRed()), Math.abs(before.getGreen() - after.getGreen()), Math.abs(before.getBlue() - after.getBlue()));
        return cosine >= SLOW_SUN_COSINE && change <= max(before.getRed(), before.getGreen(), before.getBlue()) * SLOW_SUN_CHANGE;
    }

    private static float max(float a, float b, float c) {
        return Math.max(a, Math.max(b, c));
    }

    long tableAddress() {
        return table.address;
    }

    int raysLastFrame() {
        return raysLastFrame;
    }

    long address(long key) {
        Section section = sections.get(key);
        return section == null ? 0L : section.address();
    }

    /** Takes over what a section looks like now. {@code changed} are the blocks that changed, null if it is only new here. */
    void replace(VkCommandBuffer commands, long key, SectionSurfaces data, @Nullable BoundingBox changed) {
        if (data.isEmpty() && data.lamps.isEmpty()) {
            clear(key, changed);
            return;
        }

        Section section = sections.get(key);
        if (section == null) {
            section = new Section(key);
            sections.put(key, section);
        }
        SectionSurfaces old = section.data;
        if (section.buffer != null && old.looksLike(data)) {
            // the terrain itself may have changed all the same, such as a torch that shades something
            section.isSkyDue = true;
            if (changed != null) {
                addChange(key, changed, false);
            }
            return;
        }

        if (section.hasPages) {
            passOnPages(section, data);
        }
        section.data = data;
        section.releaseBuffer();
        section.buffer = memory.deviceLocal(data.bytes(), DeviceMemory.STORAGE | DeviceCopies.TARGET);
        upload(commands, section);
        isTableDirty = true;

        if (changed != null && section.isShown) {
            section.next = 0;
        } else {
            restart(section, LIGHT, changed, false);
        }
        if (changed != null) {
            addChange(key, changed, !old.lamps.equals(data.lamps));
        }
    }

    /** The section has nothing in it that light could fall on. */
    void clear(long key, @Nullable BoundingBox changed) {
        Section section = sections.get(key);
        boolean hadLamps = section != null && !section.data.lamps.isEmpty();
        remove(key);
        if (changed != null) {
            addChange(key, changed, hadLamps);
        }
    }

    void remove(long key) {
        Section section = sections.remove(key);
        if (section == null) {
            return;
        }
        takePages(section);
        section.releaseBuffer();
        section.buffer = null;
        isTableDirty = true;
    }

    /** Surfaces that are still there keep their light until there is something better. Both lists are sorted. */
    private void passOnPages(Section section, SectionSurfaces data) {
        SectionSurfaces.Surface[] old = section.data.surfaces;
        int next = 0;
        fresh.removeIf(surface -> surface.section == section);
        for (int i = 0; i < data.surfaces.length; i++) {
            SectionSurfaces.Surface surface = data.surfaces[i];
            while (next < old.length && old[next].key() < surface.key()) {
                freePage(old[next++]);
            }
            if (next < old.length && old[next].key() == surface.key()) {
                surface.page = old[next++].page;
            } else if (!freePages.isEmpty()) {
                surface.page = freePages.popInt();
                fresh.add(new FreshSurface(section, i));
            }
        }
        while (next < old.length) {
            freePage(old[next++]);
        }
    }

    private void givePages(Section section) {
        section.hasPages = true;
        section.isUploadDue = true;
        for (SectionSurfaces.Surface surface : section.data.surfaces) {
            if (!freePages.isEmpty()) {
                surface.page = freePages.popInt();
            }
        }
        restart(section, LIGHT, null, false);
    }

    private void takePages(Section section) {
        fresh.removeIf(surface -> surface.section == section);
        for (SectionSurfaces.Surface surface : section.data.surfaces) {
            freePage(surface);
        }
        section.hasPages = false;
        section.isUploadDue = true;
        section.isShown = false;
        section.strength = 0;
        section.stage = LIGHT;
        isTableDirty = true;
    }

    private void freePage(SectionSurfaces.Surface surface) {
        if (surface.page != SectionSurfaces.NO_PAGE) {
            freePages.add(surface.page);
            surface.page = SectionSurfaces.NO_PAGE;
        }
    }

    private void upload(VkCommandBuffer commands, Section section) {
        if (section.buffer != null) {
            DeviceCopies.write(commands, memory, section.buffer, section.data::write);
        }
    }

    /** Goes back to {@code stage}, or further if it wasn't there yet. */
    private static void restart(Section section, int stage, @Nullable BoundingBox change, boolean isFading) {
        // a slow change doesn't soften one that has to show at once and hasn't yet
        section.isFading = isFading && section.isShown && (section.isFading || section.hasResult());
        if (section.hasResult()) {
            section.restartTime = System.nanoTime();
        }
        section.stage = Math.min(section.stage, stage);
        section.next = 0;
        section.isAtBorder = false;
        if (change != null) {
            section.change = change;
        }
    }

    /** Works out everything again that these sections and those next to them have to do with. */
    private void relight(Collection<Section> relit, @Nullable BoundingBox change, boolean isFading) {
        for (Section section : relit) {
            restart(section, LIGHT, change, isFading);
        }
        if (relit.isEmpty()) {
            return;
        }
        for (Section section : sections.values()) {
            if (section.stage > BOUNCE && isWithin(1, section.pos, relit)) {
                restart(section, BOUNCE, change, isFading);
            }
        }
    }

    /** Whether any of these sections is at most that many sections away from {@code pos}. */
    private static boolean isWithin(int reach, SectionPos pos, Collection<Section> others) {
        for (Section other : others) {
            if (distance(pos, other.pos) <= reach) {
                return true;
            }
        }
        return false;
    }

    private void addChange(long key, BoundingBox blocks, boolean haveLampsChanged) {
        Change earlier = changes.get(key);
        changes.put(key, earlier == null ? new Change(blocks, haveLampsChanged)
                : new Change(BoundingBox.encapsulating(earlier.blocks, blocks), haveLampsChanged || earlier.haveLampsChanged));
    }

    /**
     * Lets the light follow changes. Where it is still busy with the last ones they wait for its first result, or flowing
     * lava would have it start over and over without ever getting anywhere.
     */
    private void followChanges() {
        if (changes.isEmpty()) {
            return;
        }

        long now = System.nanoTime();
        List<Section> busy = new ArrayList<>();
        for (Section section : sections.values()) {
            if (section.isReady && !section.hasResult() && now - section.restartTime > BURST_NANOSECONDS) {
                busy.add(section);
            }
        }

        LongArrayList next = new LongArrayList();
        for (LongIterator keys = changes.keySet().iterator(); keys.hasNext(); ) {
            long key = keys.nextLong();
            if (!isWithin(2, SectionPos.of(key), busy)) {
                next.add(key);
            }
        }
        for (int i = 0; i < next.size(); i++) {
            long key = next.getLong(i);
            Change change = changes.remove(key);
            invalidate(SectionPos.of(key), change.blocks, change.haveLampsChanged);
        }
    }

    /** Starts over everywhere that the blocks in {@code change} could make a difference. */
    private void invalidate(SectionPos changed, BoundingBox change, boolean haveLampsChanged) {
        List<Section> near = new ArrayList<>();
        for (Section section : sections.values()) {
            if (distance(section.pos, changed) <= 1) {
                near.add(section);
            }
        }
        if (haveLampsChanged) {
            relight(near, change, false);
        } else {
            // what this does to light that has bounced on from there is too little to be seen
            for (Section section : near) {
                restart(section, LIGHT, change, false);
            }
        }

        List<Section> shaded = new ArrayList<>();
        for (Section section : sections.values()) {
            if (distance(section.pos, changed) > 1 && section.data.hasSky && isInSunPath(section.pos, changed)) {
                shaded.add(section);
            }
        }
        relight(shaded, change, false);
    }

    private static int distance(SectionPos a, SectionPos b) {
        return Math.max(Math.abs(a.x() - b.x()), Math.max(Math.abs(a.y() - b.y()), Math.abs(a.z() - b.z())));
    }

    /** Whether {@code blocker} lies between {@code section} and the sun, or close to that line. */
    private boolean isInSunPath(SectionPos section, SectionPos blocker) {
        VoxelSun sun = sources == null ? null : sources.sun();
        if (sun == null) {
            return false;
        }
        float x = (blocker.x() - section.x()) * 16.0F;
        float y = (blocker.y() - section.y()) * 16.0F;
        float z = (blocker.z() - section.z()) * 16.0F;
        float along = x * sun.getX() + y * sun.getY() + z * sun.getZ();
        return along > 0 && along <= SUN_REACH
                && max(Math.abs(x - sun.getX() * along), Math.abs(y - sun.getY() * along), Math.abs(z - sun.getZ() * along)) <= 24;
    }

    private List<TracedLamp> lampsReaching(Section section) {
        List<TracedLamp> found = new ArrayList<>();
        int minX = section.pos.minBlockX();
        int minY = section.pos.minBlockY();
        int minZ = section.pos.minBlockZ();
        for (int i = 0; i < NEIGHBORS; i++) {
            Section neighbor = neighbor(section, i);
            if (neighbor == null) {
                continue;
            }
            for (SectionSurfaces.Lamp lamp : neighbor.data.lamps) {
                float x = neighbor.pos.minBlockX() + lamp.x();
                float y = neighbor.pos.minBlockY() + lamp.y();
                float z = neighbor.pos.minBlockZ() + lamp.z();
                float dx = x - Math.clamp(x, (float) minX, minX + 16.0F);
                float dy = y - Math.clamp(y, (float) minY, minY + 16.0F);
                float dz = z - Math.clamp(z, (float) minZ, minZ + 16.0F);
                float distance = dx * dx + dy * dy + dz * dz;
                if (distance < lamp.radius() * lamp.radius()) {
                    found.add(new TracedLamp(neighbor.pos, lamp, distance));
                }
            }
        }
        if (found.size() <= MAX_LAMPS) {
            return found;
        }
        found.sort(Comparator.comparingDouble(TracedLamp::distance));
        return found.subList(0, MAX_LAMPS);
    }

    /** One of the {@link #NEIGHBORS}, null if nothing is known about it. */
    private @Nullable Section neighbor(Section section, int index) {
        return sections.get(SectionPos.offset(section.key, index % 3 - 1, index / 9 - 1, index / 3 % 3 - 1));
    }

    /** Light levels of a section changed, which can mean that the sky does or doesn't reach it any more. */
    void lightChanged(long key) {
        Section section = sections.get(key);
        if (section != null) {
            section.isSkyDue = true;
        }
    }

    /** Whether {@link #record} has something to do. */
    boolean needsRecording() {
        long now = System.nanoTime();
        frameSeconds = Math.min((now - lastFrame) / 1.0e9F, 0.1F);
        lastFrame = now;

        boolean isAnyDue = false;
        for (Section section : sections.values()) {
            if (section.isShown && section.strength < 1) {
                section.strength = Math.min(section.strength + frameSeconds / FADE_IN_SECONDS, 1.0F);
                isTableDirty = true;
            }
            isAnyDue |= section.isSkyDue || section.isUploadDue;
        }
        return isTableDirty || isAnyDue;
    }

    /** Brings the tables that shaders look things up in up to date. */
    void record(VkCommandBuffer commands, ClientLevel level) {
        int skyChecks = 0;
        for (Section section : sections.values()) {
            if (!section.isSkyDue) {
                continue;
            }
            if (skyChecks++ == SKY_CHECKS_PER_FRAME) {
                break;
            }
            section.isSkyDue = false;
            if (SurfaceCollector.readSky(level, section.pos.origin(), section.data)) {
                section.isUploadDue = true;
                relight(List.of(section), null, false);
            }
        }

        for (Section section : sections.values()) {
            if (section.isUploadDue) {
                section.isUploadDue = false;
                upload(commands, section);
            }
        }

        if (isTableDirty) {
            isTableDirty = false;
            DeviceCopies.write(commands, memory, table, this::writeTable);
        }
    }

    private void writeTable(long target) {
        MemoryUtil.memSet(target, 0, TABLE_BYTES);
        for (Section section : sections.values()) {
            // some are kept for a while after the camera has left, and could have the same place as others
            if (lastCamera == null || !isInRange(section.pos, lastCamera, 1)) {
                continue;
            }
            long entry = target + (long) tableIndex(section.pos.x(), section.pos.y(), section.pos.z()) * TABLE_ENTRY_BYTES;
            MemoryUtil.memPutLong(entry, section.address());
            MemoryUtil.memPutFloat(entry + 8, section.strength);
        }
    }

    /** Hands out the work of this frame. {@code isVisible} tells which sections were on screen lately. */
    void schedule(TracedTerrain terrain, BlockPos camera, LightSources sources, LongPredicate isVisible, SurfaceTracer tracer) {
        follow(sources);
        followChanges();
        updateReadiness(terrain, SectionPos.of(camera));

        int rays = scheduleFresh(tracer);
        List<Section> waiting = new ArrayList<>();
        for (Section section : sections.values()) {
            if (section.isReady && !section.isDone()) {
                waiting.add(section);
            }
        }
        int budget = tracer.pace().rays(frameSeconds, effortFor(waiting, camera));
        Comparator<Section> byUrgency = Comparator.comparingDouble(section -> urgency(section, camera, isVisible));
        boolean hasAdvanced = true;

        // one stage after the other as long as there are rays left. The tracer draws them in that order, too
        while (rays < budget && hasAdvanced && !waiting.isEmpty()) {
            hasAdvanced = false;
            waiting.sort(byUrgency);
            for (Section section : waiting) {
                if (rays >= budget) {
                    break;
                }
                if (canAdvance(section)) {
                    rays += advance(section, budget - rays, tracer);
                    hasAdvanced = true;
                }
            }
            waiting.removeIf(Section::isDone);
        }
        raysLastFrame = rays;
    }

    private static RayPace.Effort effortFor(List<Section> waiting, BlockPos camera) {
        boolean isOnlyFading = true;
        for (Section section : waiting) {
            if (section.change != null && distance(section.change, camera) <= URGENT_DISTANCE) {
                return RayPace.Effort.URGENT;
            }
            isOnlyFading &= section.isFading;
        }
        return isOnlyFading ? RayPace.Effort.CALM : RayPace.Effort.NORMAL;
    }

    private void follow(LightSources sources) {
        LightSources old = this.sources;
        if (old == null || old.equals(sources)) {
            this.sources = sources;
            return;
        }

        boolean isOnlySun = new LightSources(sources.sun(), old.lampBrightness(), old.glowBrightness()).equals(sources);
        boolean isSlow = isOnlySun && isSlowChange(old.sun(), sources.sun());
        // a slow graphics card would never get to the end if every step of the sun made it start over
        if (isSlow && hasUnfinished()) {
            return;
        }

        this.sources = sources;
        List<Section> affected = new ArrayList<>();
        for (Section section : sections.values()) {
            if (!isOnlySun || section.data.hasSky) {
                affected.add(section);
            }
        }
        relight(affected, null, isSlow);
    }

    private boolean hasUnfinished() {
        for (Section section : sections.values()) {
            if (section.isReady && !section.isDone()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isInRange(SectionPos pos, SectionPos camera, int margin) {
        return Math.abs(pos.x() - camera.x()) <= RADIUS + margin && Math.abs(pos.y() - camera.y()) <= RADIUS_Y + margin
                && Math.abs(pos.z() - camera.z()) <= RADIUS + margin;
    }

    private void updateReadiness(TracedTerrain terrain, SectionPos camera) {
        if (terrain.buildVersion() == lastBuildVersion && camera.equals(lastCamera)) {
            return;
        }
        lastBuildVersion = terrain.buildVersion();
        lastCamera = camera;
        isTableDirty = true;
        for (Section section : sections.values()) {
            section.isReady = isInRange(section.pos, camera, 0) && areSurroundingsBuilt(terrain, section.pos);
        }

        // all pages that aren't needed any more are free before others get some
        List<Section> withoutPages = new ArrayList<>();
        for (Section section : sections.values()) {
            if (section.hasPages && !isInRange(section.pos, camera, 1)) {
                takePages(section);
            } else if (section.isReady && !section.hasPages) {
                withoutPages.add(section);
            }
        }
        withoutPages.sort(Comparator.comparingInt(section -> distance(section.pos, camera)));
        withoutPages.forEach(this::givePages);

        // those that were at the border and aren't any more
        for (Section section : sections.values()) {
            if (section.isAtBorder && section.isReady && !hasBorder(section)) {
                restart(section, BOUNCE, null, true);
            }
        }
    }

    private boolean hasBorder(Section section) {
        for (int i = 0; i < NEIGHBORS; i++) {
            Section neighbor = neighbor(section, i);
            if (neighbor != null && !neighbor.isReady) {
                return true;
            }
        }
        return false;
    }

    private static boolean areSurroundingsBuilt(TracedTerrain terrain, SectionPos pos) {
        for (int y = -1; y <= 1; y++) {
            for (int z = -1; z <= 1; z++) {
                for (int x = -1; x <= 1; x++) {
                    if (!terrain.isBuilt(pos.x() + x, pos.y() + y, pos.z() + z)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private boolean canAdvance(Section section) {
        if (section.isUploadDue) {
            return false;
        }
        int required = requiredStage(section.stage);
        for (int i = 0; i < NEIGHBORS; i++) {
            Section neighbor = neighbor(section, i);
            if (neighbor != null && neighbor.isReady && neighbor.stage < required) {
                return false;
            }
        }
        return true;
    }

    /** What changed comes first, then what is on screen, each from near to far. */
    private static double urgency(Section section, BlockPos camera, LongPredicate isVisible) {
        // a first result everywhere is worth more than the best one nearby
        double later = Math.max(section.stage - GATHER, 0) * 48.0;
        if (section.change != null) {
            return distance(section.pos, section.change.getCenter()) + later - 400;
        }
        return distance(section.pos, camera) + later + (isVisible.test(section.key) ? 0 : 200);
    }

    private static double distance(SectionPos section, BlockPos pos) {
        return distance(new BoundingBox(section.minBlockX(), section.minBlockY(), section.minBlockZ(),
                section.maxBlockX(), section.maxBlockY(), section.maxBlockZ()), pos);
    }

    private static double distance(BoundingBox blocks, BlockPos pos) {
        int x = pos.getX() - Math.clamp(pos.getX(), blocks.minX(), blocks.maxX());
        int y = pos.getY() - Math.clamp(pos.getY(), blocks.minY(), blocks.maxY());
        int z = pos.getZ() - Math.clamp(pos.getZ(), blocks.minZ(), blocks.maxZ());
        return Math.sqrt(x * x + y * y + z * z);
    }

    /**
     * Pages still have the light of another surface in them that used them before. Those that can already be seen get their
     * own in the same frame, all others are emptied, which makes the shader leave them out.
     */
    private int scheduleFresh(SurfaceTracer tracer) {
        int rays = 0;
        int done = 0;
        Section lampsOf = null;
        int lamps = SurfaceTracer.NO_LAMPS;
        for (FreshSurface next : fresh) {
            Section section = next.section;
            if (!section.isShown) {
                continue;
            }
            SectionSurfaces.Surface surface = section.data.surfaces[next.index];
            if (!section.isReady || done >= MAX_FRESH_PER_FRAME) {
                tracer.empty(section.pos, surface);
                continue;
            }

            if (lampsOf != section) {
                lampsOf = section;
                lamps = tracer.lamps(lampsReaching(section), sources);
            }
            rays += tracer.light(section.pos, surface, next.index, section.buffer.address, lamps);
            for (int bounce = 0; bounce < BOUNCES; bounce++) {
                rays += tracer.bounce(section.pos, surface, bounce);
            }
            rays += tracer.gather(section.pos, surface, 0);
            tracer.filter(section.pos, surface, 1);
            done++;
        }
        fresh.clear();
        return rays;
    }

    /** Does the work of the stage for one surface after the other, until there are none or no rays left. */
    private int advance(Section section, int budget, SurfaceTracer tracer) {
        SectionSurfaces.Surface[] surfaces = section.data.surfaces;
        int stage = section.stage;
        int lamps = stage == LIGHT ? tracer.lamps(lampsReaching(section), sources) : SurfaceTracer.NO_LAMPS;
        int rays = 0;
        if (stage == BOUNCE) {
            section.isAtBorder = hasBorder(section);
        }

        while (section.next < surfaces.length && rays < budget) {
            int index = section.next++;
            SectionSurfaces.Surface surface = surfaces[index];
            if (stage == LIGHT) {
                rays += tracer.light(section.pos, surface, index, section.buffer.address, lamps);
            } else if (stage < GATHER) {
                rays += tracer.bounce(section.pos, surface, stage - BOUNCE);
            } else if (stage < FILTER) {
                rays += tracer.gather(section.pos, surface, stage - GATHER);
            } else {
                tracer.filter(section.pos, surface, 1);
            }
        }

        if (section.next >= surfaces.length) {
            section.next = 0;
            section.stage++;
            if (stage == GATHER) {
                for (SectionSurfaces.Surface surface : surfaces) {
                    tracer.filter(section.pos, surface, section.isFading ? FADE_WEIGHT : 1);
                }
                section.isShown = true;
            }
            if (section.isDone()) {
                section.change = null;
                section.isFading = false;
            }
        }
        raysTraced += rays;
        return rays;
    }

    boolean isSettled() {
        if (!fresh.isEmpty() || !changes.isEmpty()) {
            return false;
        }
        for (Section section : sections.values()) {
            if (section.isReady && (!section.isDone() || section.isSkyDue || section.strength < 1)) {
                return false;
            }
        }
        return true;
    }

    /** Numbers for the debug screen. */
    String describe() {
        int shown = 0;
        int unfinished = 0;
        long bytes = 0;
        for (Section section : sections.values()) {
            if (section.isShown) {
                shown++;
            }
            if (section.isReady && !section.isDone()) {
                unfinished++;
            }
            if (section.buffer != null) {
                bytes += section.buffer.size;
            }
        }
        return "surfaces=" + (SurfaceTracer.PAGES - freePages.size()) + "/" + SurfaceTracer.PAGES + " sections=" + shown + "/" + sections.size()
                + " unfinished=" + unfinished + " rays=" + raysLastFrame + " traced=" + raysTraced / 1_000_000 + "M tables=" + bytes / 1024 + " KB";
    }

    @Override
    public void close() {
        for (Section section : sections.values()) {
            section.releaseBuffer();
        }
        sections.clear();
        table.release();
    }
}
