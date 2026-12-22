package com.thenathe.vibrancyvulkanized.ambient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

/** A few sections of made-up blocks, solved the way the mod does it. Coordinates are absolute, and ranges include their end. */
class TestWorld {
    static final VoxelKind STONE = solid(0x808080);
    static final VoxelKind RED = solid(0xFF0000);
    static final VoxelKind TORCH = new VoxelKind(0, 0, 0, 14, 0, VoxelKind.NO_TINT, 0, null);
    static final VoxelKind LAMP = new VoxelKind(0, 0, 0, 14, 0, VoxelKind.NO_TINT, 0, new VoxelLight(1.0F, 1.0F, 1.0F, 15.0F, 0.5F, 0.5F, 0.5F));
    /** Like a slab: only its lower side is closed, and light doesn't get through that. */
    static final VoxelKind SLAB = new VoxelKind(1 << Face.DOWN, 1 << Face.DOWN, 0, 0, 0x808080, VoxelKind.NO_TINT, 0, null);

    /** The lowest and the highest block, and the same for sections. */
    static final int MIN = -32;
    static final int MAX = 47;
    private static final int MIN_SECTION = -2;
    private static final int MAX_SECTION = 2;

    interface SkyLevel {
        int at(int x, int y, int z);
    }

    final AmbientSolver solver = new AmbientSolver(MIN_SECTION, MAX_SECTION);
    final List<Long> results = new ArrayList<>();
    private final Map<BlockPos, VoxelKind> blocks = new HashMap<>();
    private SkyLevel sky = (x, y, z) -> 0;
    private final Map<Long, byte[]> levels = new HashMap<>();
    private final Map<Long, byte[]> bounce = new HashMap<>();

    static VoxelKind solid(int albedo) {
        return new VoxelKind(VoxelKind.ALL_CLOSED, VoxelKind.ALL_CLOSED, 0, 0, albedo, VoxelKind.NO_TINT, 0, null);
    }

    /** A full block that shines. */
    static VoxelKind solidLamp(int emission) {
        return new VoxelKind(VoxelKind.ALL_CLOSED, VoxelKind.ALL_CLOSED, 0, emission, 0, VoxelKind.NO_TINT, 0, null);
    }

    void set(int x, int y, int z, VoxelKind kind) {
        blocks.put(new BlockPos(x, y, z), kind);
    }

    void fill(int fromX, int toX, int fromY, int toY, int fromZ, int toZ, VoxelKind kind) {
        for (int x = fromX; x <= toX; x++) {
            for (int y = fromY; y <= toY; y++) {
                for (int z = fromZ; z <= toZ; z++) {
                    set(x, y, z, kind);
                }
            }
        }
    }

    /** All blocks from one height to another. */
    void fillLayers(int fromY, int toY, VoxelKind kind) {
        fill(MIN, MAX, fromY, toY, MIN, MAX, kind);
    }

    void setSky(SkyLevel sky) {
        this.sky = sky;
    }

    void put(int sectionX, int sectionY, int sectionZ) {
        var kinds = new char[VoxelSection.CELLS];
        var skyLevels = new byte[VoxelSection.CELLS];

        for (int cell = 0; cell < VoxelSection.CELLS; cell++) {
            int x = sectionX * 16 + (cell & 15);
            int y = sectionY * 16 + (cell >> 8);
            int z = sectionZ * 16 + (cell >> 4 & 15);
            kinds[cell] = solver.kinds.idOf(blocks.getOrDefault(new BlockPos(x, y, z), VoxelKind.AIR));
            skyLevels[cell] = (byte) sky.at(x, y, z);
        }

        solver.put(SectionPos.asLong(sectionX, sectionY, sectionZ), VoxelSection.of(kinds, skyLevels));
    }

    void putAll() {
        for (int x = MIN_SECTION; x <= MAX_SECTION; x++) {
            for (int y = MIN_SECTION; y <= MAX_SECTION; y++) {
                for (int z = MIN_SECTION; z <= MAX_SECTION; z++) {
                    put(x, y, z);
                }
            }
        }
    }

    void solve(boolean smooth, boolean bounce) {
        solve(smooth, bounce, null);
    }

    void solve(boolean smooth, boolean bounce, VoxelSun sun) {
        solver.setOptions(new AmbientOptions(smooth, bounce, 1.0F, 1.0F, sun));
        settle();
    }

    void settle() {
        results.clear();

        do {
            AmbientResult result = solver.step();

            if (result != null) {
                if (result.levels() != null) {
                    levels.put(result.section(), result.levels());
                }

                if (result.bounce() != null) {
                    bounce.put(result.section(), result.bounce());
                }

                results.add(result.section());
            }
        } while (!solver.isIdle());
    }

    /** Levels from 0 to 15. */
    float blockLight(int x, int y, int z) {
        return read(levels, x, y, z, 0) * 15;
    }

    float skyLight(int x, int y, int z) {
        return read(levels, x, y, z, 1) * 15;
    }

    float bounce(int x, int y, int z) {
        return bounce(x, y, z, 0);
    }

    float bounce(int x, int y, int z, int channel) {
        return read(bounce, x, y, z, channel) * AmbientSolver.MAX_BOUNCE;
    }

    /** Sections of nothing but air have no tile. What is on the ground at their bottom is in the one below. */
    private static float read(Map<Long, byte[]> tiles, int x, int y, int z, int channel) {
        int sectionX = x >> 4;
        int sectionY = y >> 4;
        int sectionZ = z >> 4;
        boolean hasTile = tiles.containsKey(SectionPos.asLong(sectionX, sectionY, sectionZ));
        return readFrom(tiles, sectionX, hasTile || y % 16 != 0 ? sectionY : sectionY - 1, sectionZ, x, y, z, channel);
    }

    /** Reads a block from the tile of another section, which has it if it is next to that section. */
    float blockLightFrom(int sectionX, int sectionY, int sectionZ, int x, int y, int z) {
        return readFrom(levels, sectionX, sectionY, sectionZ, x, y, z, 0) * 15;
    }

    float bounceFrom(int sectionX, int sectionY, int sectionZ, int x, int y, int z) {
        return readFrom(bounce, sectionX, sectionY, sectionZ, x, y, z, 0) * AmbientSolver.MAX_BOUNCE;
    }

    private static float readFrom(Map<Long, byte[]> tiles, int sectionX, int sectionY, int sectionZ, int x, int y, int z, int channel) {
        byte[] tile = tiles.get(SectionPos.asLong(sectionX, sectionY, sectionZ));

        if (tile == null) {
            return 0.0F;
        }

        int index = AmbientTile.index(
                x - sectionX * 16 + AmbientTile.MARGIN,
                y - sectionY * 16 + AmbientTile.MARGIN,
                z - sectionZ * 16 + AmbientTile.MARGIN
        );
        return (tile[index + channel] & 0xFF) / 255.0F;
    }
}
