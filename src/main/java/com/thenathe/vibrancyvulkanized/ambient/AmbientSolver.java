package com.thenathe.vibrancyvulkanized.ambient;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.core.SectionPos;

/**
 * Keeps the blocks around the camera and works out what light does in them, one section at a time and nearest first. Knows
 * what has to be worked out again when something changes. Does not know about threads, see {@link AmbientWorker}.
 */
final class AmbientSolver {
    /** The brightest bounced light that can be stored. */
    static final float MAX_BOUNCE = 0.3F;

    private static final int SUN_REACH = 4;

    private static final class Section {
        final long key;
        final int x;
        final int y;
        final int z;
        final VoxelSection blocks;
        int[] lamps = new int[0];
        /** Lit by lamps and the sun only. */
        LitSurfaces direct;
        /** With the light of other surfaces. */
        LitSurfaces surfaces;
        boolean isDirectDirty = true;
        boolean areSurfacesDirty = true;
        boolean areLevelsDirty = true;
        boolean isBounceDirty = true;
        /** On screen lately, which puts it before all that aren't. */
        boolean isWanted;

        Section(long key, VoxelSection blocks) {
            this.key = key;
            this.blocks = blocks;
            x = SectionPos.x(key);
            y = SectionPos.y(key);
            z = SectionPos.z(key);
        }
    }

    final VoxelKinds kinds = new VoxelKinds();

    private final int minSectionY;
    private final int maxSectionY;
    private final VoxelGrid grid = new VoxelGrid(kinds);
    private final RoundLight roundLight = new RoundLight(grid);
    private final BounceLight bounceLight = new BounceLight(grid);

    private final Long2ObjectOpenHashMap<Section> sections = new Long2ObjectOpenHashMap<>();
    private AmbientOptions options = new AmbientOptions(false, false, 1.0F, 1.0F, null);
    private int centerX;
    private int centerY;
    private int centerZ;
    /** The section that the grid was filled for. */
    private long loaded = Long.MIN_VALUE;
    private boolean isIdle = true;

    private final byte[] blockLevels = new byte[RoundLight.CELLS];
    private final byte[] skyLevels = new byte[RoundLight.CELLS];
    private final float[] bounce = new float[BounceLight.CELLS * 3];
    private final boolean[] isLit = new boolean[BounceLight.CELLS];

    /** Takes the lowest and the highest section of the level, both included. */
    AmbientSolver(int minSectionY, int maxSectionY) {
        this.minSectionY = minSectionY;
        this.maxSectionY = maxSectionY;
    }

    void setCenter(long center) {
        centerX = SectionPos.x(center);
        centerY = SectionPos.y(center);
        centerZ = SectionPos.z(center);
    }

    void setOptions(AmbientOptions options) {
        AmbientOptions old = this.options;
        this.options = options;

        boolean isLightNew = !Objects.equals(options.sun(), old.sun())
                || options.lightBrightness() != old.lightBrightness()
                || options.glowBrightness() != old.glowBrightness();

        for (Section section : sections.values()) {
            section.areLevelsDirty |= options.smooth() && !old.smooth();

            if (options.bounce() && !old.bounce()) {
                section.isBounceDirty = true;
                section.areSurfacesDirty = true;
                section.isDirectDirty = true;
            } else if (isLightNew) {
                section.isDirectDirty = true;
            }
        }
    }

    void setWanted(long key) {
        Section section = sections.get(key);

        if (section != null) {
            section.isWanted = true;
        }
    }

    /** Works out the light of a section again although nothing has changed. */
    void redo(long key) {
        Section section = sections.get(key);

        if (section != null) {
            section.areLevelsDirty = true;
            section.isBounceDirty = true;
        }
    }

    void put(long key, VoxelSection blocks) {
        Section old = sections.get(key);

        if (old != null && old.blocks.hasSameBlocks(blocks)) {
            if (!old.blocks.hasSameSky(blocks)) {
                replace(old, blocks);
                forEachAround(key, section -> section.areLevelsDirty = true);
                sections.get(key).isDirectDirty = true;
            }

            return;
        }

        replace(old == null ? new Section(key, blocks) : old, blocks);
        forEachAround(key, section -> {
            section.areLevelsDirty = true;
            section.isDirectDirty = true;
            section.areSurfacesDirty = true;
            section.isBounceDirty = true;
        });
        invalidateShade(key);
    }

    private void replace(Section old, VoxelSection blocks) {
        var section = new Section(old.key, blocks);
        section.lamps = blocks.find(kind -> kinds.get(kind).light() != null);
        section.direct = old.direct;
        section.surfaces = old.surfaces;
        section.isDirectDirty = old.isDirectDirty;
        section.areSurfacesDirty = old.areSurfacesDirty;
        section.areLevelsDirty = old.areLevelsDirty;
        section.isWanted = old.isWanted;
        section.isBounceDirty = old.isBounceDirty;
        sections.put(old.key, section);
        loaded = Long.MIN_VALUE;
    }

    void remove(long key) {
        sections.remove(key);
        loaded = Long.MIN_VALUE;
    }

    int sectionCount() {
        return sections.size();
    }

    private void forEachAround(long key, Consumer<Section> action) {
        for (int y = -1; y <= 1; y++) {
            for (int z = -1; z <= 1; z++) {
                for (int x = -1; x <= 1; x++) {
                    Section section = sections.get(SectionPos.offset(key, x, y, z));

                    if (section != null) {
                        action.accept(section);
                    }
                }
            }
        }
    }

    /** Sections that the changed one could be keeping the sun from. */
    private void invalidateShade(long key) {
        VoxelSun sun = options.sun();

        if (sun == null) {
            return;
        }

        for (Section section : sections.values()) {
            int dx = SectionPos.x(key) - section.x;
            int dy = SectionPos.y(key) - section.y;
            int dz = SectionPos.z(key) - section.z;
            float along = dx * sun.x() + dy * sun.y() + dz * sun.z();

            if (along > 0 && along <= SUN_REACH + 1) {
                float away = Math.max(
                        Math.abs(dx - sun.x() * along),
                        Math.max(Math.abs(dy - sun.y() * along), Math.abs(dz - sun.z() * along))
                );

                if (away <= 1.5F) {
                    section.isDirectDirty = true;
                }
            }
        }
    }

    /** Does the most urgent piece of work. Returns null if that has nothing to show, {@link #isIdle} says if there is more to do. */
    AmbientResult step() {
        Section section = next();
        isIdle = section == null;

        if (section == null) {
            return null;
        }

        if (options.bounce()) {
            updateSurfaces(section);
        }

        boolean needsLevels = options.smooth() && section.areLevelsDirty;
        boolean needsBounce = options.bounce() && section.isBounceDirty;

        if (section.blocks.isAllAir() || !isReady(section) || (!needsLevels && !needsBounce)) {
            return null;
        }

        byte[] levels = needsLevels ? solveLevels(section) : null;
        byte[] bounce = needsBounce ? solveBounce(section) : null;
        return new AmbientResult(section.key, levels, bounce);
    }

    boolean isIdle() {
        return isIdle;
    }

    private Section next() {
        Section best = null;
        int bestDistance = Integer.MAX_VALUE;

        for (Section section : sections.values()) {
            boolean needsSurfaces = options.bounce() && (section.isDirectDirty || section.areSurfacesDirty);
            // air has nothing in it that could be lit, but can have the floor of the section below in front of it
            boolean needsResult = !section.blocks.isAllAir()
                    && ((options.smooth() && section.areLevelsDirty) || (options.bounce() && section.isBounceDirty));

            if (!needsSurfaces && !needsResult) {
                continue;
            }

            int distance = Math.max(Math.abs(section.x - centerX), Math.abs(section.z - centerZ))
                    + Math.abs(section.y - centerY)
                    + (section.isWanted ? 0 : 100);

            if (distance < bestDistance && (needsSurfaces || isReady(section))) {
                best = section;
                bestDistance = distance;
            }
        }

        return best;
    }

    /** Whether everything next to it is known, as far as there is anything. */
    private boolean isReady(Section section) {
        for (int y = section.y - 1; y <= section.y + 1; y++) {
            if (y < minSectionY || y > maxSectionY) {
                continue;
            }

            for (int z = section.z - 1; z <= section.z + 1; z++) {
                for (int x = section.x - 1; x <= section.x + 1; x++) {
                    if (!sections.containsKey(SectionPos.asLong(x, y, z))) {
                        return false;
                    }
                }
            }
        }

        return true;
    }

    private void load(Section section) {
        if (loaded == section.key) {
            return;
        }

        var blocks = new VoxelSection[27];

        for (int i = 0; i < blocks.length; i++) {
            Section neighbor = neighbor(section, i);
            blocks[i] = neighbor == null ? null : neighbor.blocks;
        }

        grid.load(blocks);
        loaded = section.key;
    }

    /** One of the 27 sections around one, numbered y, z, x. Null if it isn't known. */
    private Section neighbor(Section section, int index) {
        return sections.get(SectionPos.asLong(section.x + index % 3 - 1, section.y + index / 9 - 1, section.z + index / 3 % 3 - 1));
    }

    private byte[] solveLevels(Section section) {
        load(section);
        roundLight.solveBlockLight(blockLevels);
        roundLight.solveSkyLight(skyLevels);
        section.areLevelsDirty = false;

        var tile = new byte[AmbientTile.BYTES];
        int cell = 0;

        for (int y = 0; y < RoundLight.SIZE; y++) {
            for (int z = 0; z < RoundLight.SIZE; z++) {
                for (int x = 0; x < RoundLight.SIZE; x++) {
                    int index = VoxelGrid.index(RoundLight.FIRST + x, RoundLight.FIRST + y, RoundLight.FIRST + z);

                    if (!VoxelGrid.isSolid(grid.closedToLight, index)) {
                        int target = AmbientTile.index(x, y, z);
                        tile[target] = blockLevels[cell];
                        tile[target + 1] = skyLevels[cell];
                        tile[target + 3] = -1;
                    }

                    cell++;
                }
            }
        }

        return tile;
    }

    private void updateDirect(Section section) {
        if (!section.isDirectDirty) {
            return;
        }

        section.isDirectDirty = false;

        if (section.blocks.isAllAir() && areNeighborsAir(section)) {
            section.direct = LitSurfaces.DARK;
            return;
        }

        load(section);

        LitSurfaces direct = bounceLight.light(lampsAround(section), options.sun(), options.glowBrightness(), (x, y, z) -> {
            Section far = sections.get(SectionPos.asLong(section.x + (x >> 4), section.y + (y >> 4), section.z + (z >> 4)));
            return far == null ? 0 : kinds.closedToRays()[far.blocks.kindAt(VoxelSection.index(x & 15, y & 15, z & 15))];
        });

        if (section.direct == null || !section.direct.isSameAs(direct)) {
            section.direct = direct;
            forEachAround(section.key, neighbor -> neighbor.areSurfacesDirty = true);
        }
    }

    private ArrayList<PlacedLight> lampsAround(Section section) {
        var lamps = new ArrayList<PlacedLight>();
        float brightness = options.lightBrightness();

        for (int i = 0; i < 27; i++) {
            Section neighbor = neighbor(section, i);

            if (neighbor == null) {
                continue;
            }

            for (int cell : neighbor.lamps) {
                VoxelLight light = kinds.get(neighbor.blocks.kindAt(cell)).light();
                lamps.add(new PlacedLight(
                        new VoxelLight(
                                light.red() * brightness,
                                light.green() * brightness,
                                light.blue() * brightness,
                                light.radius(),
                                light.offsetX(),
                                light.offsetY(),
                                light.offsetZ()
                        ),
                        (neighbor.x - section.x) * 16 + (cell & 15) + light.offsetX(),
                        (neighbor.y - section.y) * 16 + (cell >> 8) + light.offsetY(),
                        (neighbor.z - section.z) * 16 + (cell >> 4 & 15) + light.offsetZ()
                ));
            }
        }

        return lamps;
    }

    private void updateSurfaces(Section section) {
        updateDirect(section);

        if (!section.areSurfacesDirty) {
            return;
        }

        LitSurfaces[] direct = directAround(section);
        section.areSurfacesDirty = false;
        load(section);
        LitSurfaces surfaces = bounceLight.bounce(direct);

        if (section.surfaces == null || !section.surfaces.isSameAs(surfaces)) {
            section.surfaces = surfaces;
            forEachAround(section.key, neighbor -> neighbor.isBounceDirty = true);
        }
    }

    /** What lamps and the sun light in the 27 sections around one, brought up to date. Those that aren't known are dark. */
    private LitSurfaces[] directAround(Section section) {
        var direct = new LitSurfaces[27];

        for (int i = 0; i < direct.length; i++) {
            Section neighbor = neighbor(section, i);

            if (neighbor != null) {
                updateDirect(neighbor);
            }

            direct[i] = neighbor == null || neighbor.direct == null ? LitSurfaces.DARK : neighbor.direct;
        }

        return direct;
    }

    /** The same with the light of other surfaces. */
    private LitSurfaces[] surfacesAround(Section section) {
        var surfaces = new LitSurfaces[27];

        for (int i = 0; i < surfaces.length; i++) {
            Section neighbor = neighbor(section, i);

            if (neighbor != null) {
                updateSurfaces(neighbor);
            }

            surfaces[i] = neighbor == null || neighbor.surfaces == null ? LitSurfaces.DARK : neighbor.surfaces;
        }

        return surfaces;
    }

    private boolean areNeighborsAir(Section section) {
        for (int i = 0; i < 27; i++) {
            Section neighbor = neighbor(section, i);

            if (neighbor != null && !neighbor.blocks.isAllAir()) {
                return false;
            }
        }

        return true;
    }

    private byte[] solveBounce(Section section) {
        LitSurfaces[] surfaces = surfacesAround(section);
        load(section);
        bounceLight.gather(surfaces, bounce, isLit);
        section.isBounceDirty = false;

        var tile = new byte[AmbientTile.BYTES];
        // the tile has a wider margin than the result
        int offset = (AmbientTile.SIZE - BounceLight.SIZE) / 2;
        int cell = 0;

        for (int y = 0; y < BounceLight.SIZE; y++) {
            for (int z = 0; z < BounceLight.SIZE; z++) {
                for (int x = 0; x < BounceLight.SIZE; x++) {
                    if (isLit[cell]) {
                        int target = AmbientTile.index(x + offset, y + offset, z + offset);
                        tile[target] = encode(bounce[cell * 3]);
                        tile[target + 1] = encode(bounce[cell * 3 + 1]);
                        tile[target + 2] = encode(bounce[cell * 3 + 2]);
                        tile[target + 3] = -1;
                    }

                    cell++;
                }
            }
        }

        return tile;
    }

    private static byte encode(float value) {
        return (byte) Math.min(Math.round(value / MAX_BOUNCE * 255), 255);
    }
}
