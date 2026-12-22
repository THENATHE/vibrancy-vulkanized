package com.thenathe.vibrancyvulkanized.rt;

import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndLightGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.typho.vibrancy.BlockLightType;

/** Finds the surfaces and lamps of sections for global illumination. Holds on to the light files of the time it was made. */
final class SurfaceCollector {
    private static final Direction[] DIRECTIONS = Direction.values();

    private final Map<BlockState, BlockLightType.Raytraced.Info> lamps = BlockLightType.Raytraced.registry;
    private final Map<BlockState, BlockLightType.Subtle.Info> glows = BlockLightType.Subtle.registry;

    SectionMesh.SurfaceReader into(SectionSurfaces.Builder surfaces) {
        return (state, x, y, z, corners, uvs, tint) -> {
            BlockLightType.Subtle.Info glow = glows.get(state);
            surfaces.add(x, y, z, corners, uvs, tint, glow == null ? 0 : glow.color());
        };
    }

    /** Adds what quads can't tell, with {@code blocks} being where the section at {@code origin} was read from. */
    SectionSurfaces complete(BlockAndLightGetter blocks, BlockPos origin, SectionSurfaces.Builder builder) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockState last = null;
        BlockLightType.Raytraced.Info light = null;
        for (int cell = 0; cell < SectionSurfaces.CELLS; cell++) {
            int x = cell & 15;
            int y = cell >> 8;
            int z = cell >> 4 & 15;
            BlockState state = blocks.getBlockState(pos.set(origin.getX() + x, origin.getY() + y, origin.getZ() + z));
            if (state != last) {
                last = state;
                light = lamps.get(state);
            }
            if (light != null) {
                builder.addLamp(new SectionSurfaces.Lamp(x + light.offset().x(), y + light.offset().y(), z + light.offset().z(),
                        light.radius(), light.color().x(), light.color().y(), light.color().z()));
            }
        }

        SectionSurfaces surfaces = builder.build();
        readSky(blocks, origin, surfaces);
        return surfaces;
    }

    /** Reads how much of the sky each surface gets, as the game knows it. Returns whether any of it has changed. */
    static boolean readSky(BlockAndLightGetter level, BlockPos origin, SectionSurfaces surfaces) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean hasChanged = false;
        surfaces.hasSky = false;
        for (SectionSurfaces.Surface surface : surfaces.surfaces) {
            pos.set(origin.getX() + (surface.cell & 15), origin.getY() + (surface.cell >> 8), origin.getZ() + (surface.cell >> 4 & 15));
            // what lies inside of a block gets the light of that block
            if (!surface.isInside()) {
                pos.move(DIRECTIONS[surface.direction()]);
            }

            int sky = level.getBrightness(LightLayer.SKY, pos);
            surfaces.hasSky = surfaces.hasSky || sky > 0;
            if (sky != surface.sky) {
                surface.sky = sky;
                hasChanged = true;
            }
        }
        return hasChanged;
    }
}
