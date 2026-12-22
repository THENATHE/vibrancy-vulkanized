package com.thenathe.vibrancyvulkanized.rt;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.typho.vibrancy.storage.RaytracedLight;
import org.jspecify.annotations.Nullable;
import org.lwjgl.vulkan.VkCommandBuffer;

/**
 * The terrain that lights can reach, in one level. A section is meshed when the first light reaches it and again when its
 * blocks change, and dropped some time after the last light has gone. With {@link TracedSurfaces} the terrain around the
 * camera is there too, for global illumination.
 */
final class TracedTerrain implements AutoCloseable {
    /** About 128 KB each, so this is up to 128 MB. Lights that don't fit keep their shadow maps. */
    static final int MAX_SECTIONS = 1024;

    /** Meshes the worker is given at once, so that new changes don't wait behind a long queue. */
    private static final int MAX_WAITING = 8;
    private static final int MAX_BUILDS_PER_FRAME = 8;
    private static final long KEEP_UNUSED = TimeUnit.SECONDS.toNanos(10);
    private static final long KEEP_SCRATCH = TimeUnit.SECONDS.toNanos(5);

    /** What meshes are made with. All of it is replaced on resource reload, and the texture coordinates in a mesh with it. */
    private record MeshInputs(@Nullable ClientLevel level, Object blockModels, Object fluidModels, Object blockColors, boolean cutoutLeaves) {
        static MeshInputs of(Minecraft client) {
            return new MeshInputs(client.level, client.getModelManager().getBlockStateModelSet(), client.getModelManager().getFluidStateModelSet(),
                    client.getBlockColors(), client.options.cutoutLeaves().get());
        }
    }

    private static final class Entry {
        final long key;
        final BlockPos origin;
        /** Null without blocks, and before the first mesh. */
        AccelerationStructures.@Nullable Section section;
        /** Null as well if they are in {@link #section}. */
        AccelerationStructures.@Nullable Section plants;
        /** Whether the structure shows this section, if maybe not its latest changes. */
        boolean isBuilt;
        boolean isDirty = true;
        boolean isWaiting;
        boolean isWanted;
        long version;
        long lastWanted;
        /** What has changed since the last mesh was asked for, in blocks. */
        @Nullable BoundingBox changes;
        @Nullable BoundingBox meshedChanges;

        Entry(long key) {
            this.key = key;
            this.origin = SectionPos.of(key).origin();
        }

        boolean hasStructures() {
            return section != null || plants != null;
        }

        void releaseStructures() {
            if (section != null) {
                section.release();
            }
            if (plants != null) {
                plants.release();
            }
        }

        void release() {
            releaseStructures();
            section = null;
            plants = null;
            isBuilt = false;
            isDirty = true;
        }
    }

    private static final class TracedLight {
        final long[] sections;
        boolean isReady;

        TracedLight(long[] sections) {
            this.sections = sections;
        }
    }

    private final ClientLevel level;
    private final AccelerationStructures structures;
    private final @Nullable TracedSurfaces surfaces;
    private final MeshInputs inputs;
    private final SectionMesher mesher;
    private final Long2ObjectOpenHashMap<Entry> entries = new Long2ObjectOpenHashMap<>();
    private final int minSectionY;
    private final int maxSectionY;

    /** Also has the lights that didn't fit, so that their sections aren't worked out again every time. */
    private Map<RaytracedLight, TracedLight> tracedLights = new IdentityHashMap<>();
    private List<? extends RaytracedLight> lights = List.of();
    private int chosen;
    private @Nullable SectionPos center;

    private int waiting;
    private long lastVersion;
    private boolean sceneChanged = true;
    private boolean hasSkipped;
    private int sectionLimit = MAX_SECTIONS;
    private long buildVersion;
    private long now = System.nanoTime();
    private long lastBuild = now;
    private int sceneBuilds;

    TracedTerrain(Minecraft client, ClientLevel level, AccelerationStructures structures, @Nullable TracedSurfaces surfaces) {
        this.level = level;
        this.structures = structures;
        this.surfaces = surfaces;
        inputs = MeshInputs.of(client);
        mesher = new SectionMesher(client, surfaces != null);
        minSectionY = level.getMinSectionY();
        maxSectionY = level.getMaxSectionY();
    }

    /** Whether it belongs to another level, or to resources that have been replaced. */
    boolean isOutdated(Minecraft client) {
        return !inputs.equals(MeshInputs.of(client));
    }

    /** Changes whenever {@link #isBuilt} does. */
    long buildVersion() {
        return buildVersion;
    }

    /** The lights that get a place in the structure, nearest first. */
    List<? extends RaytracedLight> chosenLights() {
        return lights.subList(0, chosen);
    }

    boolean isReady(RaytracedLight light) {
        TracedLight traced = tracedLights.get(light);
        return traced != null && traced.isReady;
    }

    /** {@code nearest} is sorted by distance to {@code camera}. Returns whether anything is different from the last time. */
    boolean select(List<? extends RaytracedLight> nearest, SectionPos camera) {
        SectionPos center = surfaces == null ? null : camera;
        if (Objects.equals(center, this.center) && areSameLights(nearest)) {
            return false;
        }

        Map<RaytracedLight, TracedLight> traced = new IdentityHashMap<>();
        List<long[]> reachedByLight = new ArrayList<>(nearest.size());
        for (RaytracedLight light : nearest) {
            TracedLight known = tracedLights.get(light);
            if (known == null) {
                known = new TracedLight(SectionSelection.reached(light.x, light.y, light.z, light.info.radius, minSectionY, maxSectionY));
            }
            traced.put(light, known);
            reachedByLight.add(known.sections);
        }

        long[] around = center == null ? new long[0]
                : SectionSelection.around(center, TracedSurfaces.RADIUS + 1, TracedSurfaces.RADIUS_Y + 1, minSectionY, maxSectionY);
        SectionSelection.Selection selection = SectionSelection.choose(reachedByLight, MAX_SECTIONS, around);
        this.center = center;
        sectionLimit = MAX_SECTIONS + around.length;
        tracedLights = traced;
        lights = nearest;
        chosen = selection.lights();

        for (LongIterator keys = selection.sections().iterator(); keys.hasNext(); ) {
            long key = keys.nextLong();
            if (!entries.containsKey(key)) {
                entries.put(key, new Entry(key));
            }
        }
        for (Entry entry : entries.values()) {
            boolean isWanted = selection.sections().contains(entry.key);
            if (entry.isWanted != isWanted) {
                entry.isWanted = isWanted;
                entry.lastWanted = now;
                sceneChanged = sceneChanged || entry.hasStructures();
            }
        }
        return true;
    }

    private boolean areSameLights(List<? extends RaytracedLight> nearest) {
        if (nearest.size() != lights.size()) {
            return false;
        }
        for (int i = 0; i < nearest.size(); i++) {
            if (nearest.get(i) != lights.get(i)) {
                return false;
            }
        }
        return true;
    }

    @SuppressWarnings("deprecation")
    void blockChanged(BlockPos pos) {
        // a block's faces depend on its neighbours, so one at the edge changes the next section too
        for (int x = pos.getX() - 1 >> 4; x <= pos.getX() + 1 >> 4; x++) {
            for (int y = pos.getY() - 1 >> 4; y <= pos.getY() + 1 >> 4; y++) {
                for (int z = pos.getZ() - 1 >> 4; z <= pos.getZ() + 1 >> 4; z++) {
                    Entry entry = entries.get(SectionPos.asLong(x, y, z));
                    if (entry == null) {
                        continue;
                    }
                    entry.isDirty = true;
                    if (surfaces != null) {
                        entry.changes = entry.changes == null ? new BoundingBox(pos) : entry.changes.encapsulate(pos);
                    }
                }
            }
        }
    }

    void chunkLoaded(int chunkX, int chunkZ) {
        for (Entry entry : entries.values()) {
            if (Math.abs(SectionPos.x(entry.key) - chunkX) <= 1 && Math.abs(SectionPos.z(entry.key) - chunkZ) <= 1) {
                entry.isDirty = true;
            }
        }
    }

    /** Everything is placed relative to another point from now on. */
    void originChanged() {
        sceneChanged = true;
    }

    /** Asks for the meshes that are missing. Returns whether {@link #record} has something to do. */
    boolean update() {
        now = System.nanoTime();
        dropUnused();
        requestMeshes();
        if (now - lastBuild > KEEP_SCRATCH) {
            structures.releaseScratch();
        }
        return sceneChanged || waiting > 0 || hasSkipped || structures.hasCompactionWaiting();
    }

    private void dropUnused() {
        boolean isFull = entries.size() > sectionLimit;
        entries.values().removeIf(entry -> {
            if (!level.getChunkSource().hasChunk(SectionPos.x(entry.key), SectionPos.z(entry.key))) {
                sceneChanged = sceneChanged || entry.isWanted && entry.hasStructures();
                release(entry);
                return !entry.isWanted;
            }
            if (!entry.isWanted && (isFull || now - entry.lastWanted > KEEP_UNUSED)) {
                release(entry);
                return true;
            }
            return false;
        });
    }

    private void release(Entry entry) {
        if (entry.isBuilt) {
            buildVersion++;
        }
        entry.release();
        if (surfaces != null) {
            surfaces.remove(entry.key);
        }
    }

    private void requestMeshes() {
        if (waiting >= MAX_WAITING) {
            return;
        }
        List<Entry> due = new ArrayList<>();
        for (Entry entry : entries.values()) {
            if (entry.isWanted && entry.isDirty && !entry.isWaiting && hasNeighbours(entry.key)) {
                due.add(entry);
            }
        }
        if (due.isEmpty()) {
            return;
        }

        // changes to what already casts shadows first, then the surroundings of the nearest light
        BlockPos center = this.center != null ? this.center.center() : lights.isEmpty() ? BlockPos.ZERO : lights.getFirst().pos;
        RenderRegionCache regions = new RenderRegionCache();
        due.removeIf(this::skipAir);
        due.sort(Comparator.comparing((Entry entry) -> !entry.isBuilt).thenComparingDouble(entry -> entry.origin.offset(8, 8, 8).distSqr(center)));
        for (Entry entry : due.subList(0, Math.min(due.size(), MAX_WAITING - waiting))) {
            entry.isDirty = false;
            entry.isWaiting = true;
            // never the same twice, as an entry can be dropped and come back while its mesh is being made
            entry.version = ++lastVersion;
            entry.meshedChanges = entry.changes;
            entry.changes = null;
            waiting++;
            mesher.submit(entry.key, entry.version, regions.createRegion(level, entry.key));
        }
    }

    /** A section without blocks needs no mesh. Returns whether that is the case. */
    private boolean skipAir(Entry entry) {
        LevelChunk chunk = level.getChunk(SectionPos.x(entry.key), SectionPos.z(entry.key));
        if (!chunk.getSection(chunk.getSectionIndexFromSectionY(SectionPos.y(entry.key))).hasOnlyAir()) {
            return false;
        }
        sceneChanged = sceneChanged || entry.hasStructures();
        if (surfaces != null) {
            surfaces.clear(entry.key, entry.changes);
        }
        entry.release();
        entry.isDirty = false;
        entry.isBuilt = true;
        buildVersion++;
        entry.changes = null;
        // a mesh of what was there before could still be on its way
        entry.version = ++lastVersion;
        hasSkipped = true;
        return true;
    }

    /** Meshing reads the blocks around a section too, and would take missing ones for air. */
    private boolean hasNeighbours(long key) {
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                if (!level.getChunkSource().hasChunk(SectionPos.x(key) + x, SectionPos.z(key) + z)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Records the work of this frame. {@code origin} is what every position in the structure is relative to. */
    void record(VkCommandBuffer commands, BlockPos origin) {
        sceneChanged = structures.compact(commands) || sceneChanged;

        List<Entry> built = new ArrayList<>();
        List<SectionMesh> meshes = new ArrayList<>();
        for (SectionMesher.Result result : mesher.takeFinished(MAX_BUILDS_PER_FRAME)) {
            Entry entry = entries.get(result.section());
            waiting--;
            if (entry == null || entry.version != result.version()) {
                result.mesh().free();
                continue;
            }
            entry.isWaiting = false;
            built.add(entry);
            meshes.add(result.mesh());
        }
        if (!meshes.isEmpty()) {
            build(commands, built, meshes);
        }
        if (sceneChanged) {
            structures.buildScene(commands, placements(), origin);
            sceneChanged = false;
            sceneBuilds++;
        }
    }

    /** Replaces the structures of {@code built} with ones made from the mesh at the same place in {@code meshes}. */
    private void build(VkCommandBuffer commands, List<Entry> built, List<SectionMesh> meshes) {
        // plants come after all the others
        List<SectionMesh> withPlants = new ArrayList<>(meshes);
        for (SectionMesh mesh : meshes) {
            withPlants.add(mesh.plants != null ? mesh.plants : SectionMesh.empty());
        }
        List<AccelerationStructures.@Nullable Section> sections = structures.build(commands, withPlants);
        for (int i = 0; i < built.size(); i++) {
            Entry entry = built.get(i);
            entry.releaseStructures();
            entry.section = sections.get(i);
            entry.plants = sections.get(meshes.size() + i);
            entry.isBuilt = true;
        }
        if (surfaces != null) {
            for (int i = 0; i < built.size(); i++) {
                Entry entry = built.get(i);
                SectionSurfaces found = meshes.get(i).surfaces;
                surfaces.replace(commands, entry.key, found != null ? found : SectionSurfaces.EMPTY, entry.meshedChanges);
            }
        }
        sceneChanged = true;
        buildVersion++;
        lastBuild = now;
    }

    private List<AccelerationStructures.Placement> placements() {
        List<AccelerationStructures.Placement> placements = new ArrayList<>();
        for (Entry entry : entries.values()) {
            if (!entry.isWanted) {
                continue;
            }
            if (entry.section != null) {
                long lit = surfaces == null ? 0L : surfaces.address(entry.key);
                placements.add(new AccelerationStructures.Placement(entry.section, entry.origin, lit, AccelerationStructures.MASK_TERRAIN));
            }
            if (entry.plants != null) {
                placements.add(new AccelerationStructures.Placement(entry.plants, entry.origin, 0L, AccelerationStructures.MASK_PLANTS));
            }
        }
        return placements;
    }

    /** Call after {@link #record}, which can have added what a light was waiting for. */
    void updateReadiness() {
        hasSkipped = false;
        for (int i = 0; i < lights.size(); i++) {
            TracedLight traced = tracedLights.get(lights.get(i));
            traced.isReady = i < chosen && areBuilt(traced.sections);
        }
    }

    private boolean areBuilt(long[] sections) {
        for (long section : sections) {
            if (!isBuilt(section)) {
                return false;
            }
        }
        return true;
    }

    private boolean isBuilt(long section) {
        Entry entry = entries.get(section);
        return entry != null && entry.isBuilt;
    }

    /** Whether a section shows its blocks. True above and below the world, where there are none. */
    boolean isBuilt(int x, int y, int z) {
        return y < minSectionY || y > maxSectionY || isBuilt(SectionPos.asLong(x, y, z));
    }

    /** Whether nothing is left to do until something changes. */
    boolean isSettled() {
        if (waiting != 0 || sceneChanged || structures.hasCompactionWaiting()) {
            return false;
        }
        for (Entry entry : entries.values()) {
            if (entry.isWanted && entry.isDirty && hasNeighbours(entry.key)
                    || entry.section != null && !entry.section.isFinalSize()
                    || entry.plants != null && !entry.plants.isFinalSize()) {
                return false;
            }
        }
        return true;
    }

    String describe() {
        int sections = 0;
        int empty = 0;
        int quads = 0;
        long structureBytes = 0;
        long builtBytes = 0;
        long shadingBytes = 0;
        for (Entry entry : entries.values()) {
            if (!entry.hasStructures()) {
                empty++;
            }
            for (AccelerationStructures.Section section : new AccelerationStructures.Section[] {entry.section, entry.plants}) {
                if (section != null) {
                    sections++;
                    quads += section.quads;
                    structureBytes += section.structureBytes();
                    builtBytes += section.builtSize;
                    shadingBytes += section.shadingBytes();
                }
            }
        }
        int ready = 0;
        for (RaytracedLight light : lights) {
            if (isReady(light)) {
                ready++;
            }
        }
        return "lights=" + ready + "/" + lights.size() + " sections=" + sections + " empty=" + empty + " quads=" + quads
                + " structures=" + structureBytes / 1024 + " KB (before compaction " + builtBytes / 1024 + " KB) shading=" + shadingBytes / 1024
                + " KB meshed=" + mesher.meshed() + " averageMesh=" + "%.2f".formatted(mesher.averageMilliseconds()) + " ms sceneBuilds=" + sceneBuilds;
    }

    @Override
    public void close() {
        for (Entry entry : entries.values()) {
            entry.release();
        }
        entries.clear();
        mesher.close();
    }
}
