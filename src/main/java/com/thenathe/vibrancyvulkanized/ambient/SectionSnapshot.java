package com.thenathe.vibrancyvulkanized.ambient;

import java.util.Arrays;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;

/**
 * What a section looked like at one moment, taken on the render thread for the worker to unpack. Everything that is read
 * from the level is copied.
 */
final class SectionSnapshot {
    /** Null if there is only air. */
    private final PalettedContainer<BlockState> states;
    /** Null if all levels are {@link #uniformSky}. */
    private final byte[] sky;
    private final byte uniformSky;

    private SectionSnapshot(PalettedContainer<BlockState> states, byte[] sky, byte uniformSky) {
        this.states = states;
        this.sky = sky;
        this.uniformSky = uniformSky;
    }

    static SectionSnapshot take(ClientLevel level, SectionPos pos) {
        PalettedContainer<BlockState> states = copyStates(level, pos);

        if (!level.dimensionType().hasSkyLight()) {
            return new SectionSnapshot(states, null, (byte) 0);
        }

        byte[] sky = copySky(level, pos);
        return VoxelSection.isUniform(sky) ? new SectionSnapshot(states, null, sky[0]) : new SectionSnapshot(states, sky, (byte) 0);
    }

    private static PalettedContainer<BlockState> copyStates(ClientLevel level, SectionPos pos) {
        var chunk = level.getChunk(pos.x(), pos.z());
        int index = chunk.getSectionIndexFromSectionY(pos.y());

        if (index < 0 || index >= chunk.getSections().length) {
            return null;
        }

        var section = chunk.getSection(index);
        return section.hasOnlyAir() ? null : section.getStates().copy();
    }

    private static byte[] copySky(ClientLevel level, SectionPos pos) {
        var listener = level.getLightEngine().getLayerListener(LightLayer.SKY);
        var layer = listener.getDataLayerData(pos);
        var sky = new byte[VoxelSection.CELLS];
        var cursor = new BlockPos.MutableBlockPos();

        for (int cell = 0; cell < sky.length; cell++) {
            int x = cell & 15;
            int y = cell >> 8;
            int z = cell >> 4 & 15;

            if (layer != null) {
                sky[cell] = (byte) layer.get(x, y, z);
            } else if (y == 0) {
                // without data of its own a section continues the lowest layer above it
                sky[cell] = (byte) listener.getLightValue(cursor.set(pos.minBlockX() + x, pos.minBlockY(), pos.minBlockZ() + z));
            } else {
                sky[cell] = sky[cell & 0xFF];
            }
        }

        return sky;
    }

    VoxelSection unpack(BlockKindReader reader) {
        if (states == null) {
            return new VoxelSection(null, VoxelKinds.AIR, sky, uniformSky);
        }

        var kinds = new char[VoxelSection.CELLS];
        BlockState last = null;
        char kind = VoxelKinds.AIR;

        for (int cell = 0; cell < kinds.length; cell++) {
            BlockState state = states.get(cell & 15, cell >> 8, cell >> 4 & 15);

            if (state != last) {
                last = state;
                kind = reader.idOf(state);
            }

            kinds[cell] = kind;
        }

        return VoxelSection.of(kinds, sky == null ? uniformSkyLevels() : sky);
    }

    private byte[] uniformSkyLevels() {
        var levels = new byte[VoxelSection.CELLS];
        Arrays.fill(levels, uniformSky);
        return levels;
    }
}
