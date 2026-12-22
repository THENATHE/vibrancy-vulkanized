package com.thenathe.vibrancyvulkanized.ambient;

import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.BeaconBeamBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.Shapes;
import net.typho.vibrancy.BlockLightType;

/** Finds the {@link VoxelKind} of block states. Holds on to the light data of the time it was made. */
final class BlockKindReader {
    private final VoxelKinds kinds;
    private final Map<BlockState, BlockLightType.Raytraced.Info> raytraced = BlockLightType.Raytraced.registry;
    private final Map<BlockState, BlockLightType.Subtle.Info> subtle = BlockLightType.Subtle.registry;
    private final Map<BlockState, Character> known = new IdentityHashMap<>();

    BlockKindReader(VoxelKinds kinds) {
        this.kinds = kinds;
    }

    char idOf(BlockState state) {
        Character id = known.get(state);

        if (id == null) {
            id = kinds.idOf(read(state));
            known.put(state, id);
        }

        return id;
    }

    private VoxelKind read(BlockState state) {
        if (state.isAir()) {
            return VoxelKind.AIR;
        }

        int closedToLight = closedSides(state);
        boolean isClosed = closedToLight == VoxelKind.ALL_CLOSED;
        var subtleLight = subtle.get(state);

        return new VoxelKind(
                closedToLight,
                state.getBlock() instanceof LeavesBlock ? VoxelKind.ALL_CLOSED : closedToLight,
                isClosed ? 0 : Math.max(state.getLightDampening() - 1, 0),
                state.getLightEmission(),
                surfaceColor(state),
                state.getBlock() instanceof BeaconBeamBlock glass ? glass.getColor() & 0xFFFFFF : VoxelKind.NO_TINT,
                subtleLight == null ? 0 : subtleLight.color() & 0xFFFFFF,
                lightOf(state)
        );
    }

    private VoxelLight lightOf(BlockState state) {
        var info = raytraced.get(state);

        if (info == null) {
            return null;
        }

        return new VoxelLight(
                info.color().x(), info.color().y(), info.color().z(),
                info.radius(),
                info.offset().x(), info.offset().y(), info.offset().z()
        );
    }

    /** Colours on maps are stronger than the textures they stand for. */
    private static int surfaceColor(BlockState state) {
        int color = state.getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).col;
        int red = color >> 16 & 0xFF;
        int green = color >> 8 & 0xFF;
        int blue = color & 0xFF;
        float grey = (red * 0.3F + green * 0.59F + blue * 0.11F) * 0.4F;

        return (int) (red * 0.6F + grey) << 16 | (int) (green * 0.6F + grey) << 8 | (int) (blue * 0.6F + grey);
    }

    /** The same rules as in the game's light engine, one side at a time. */
    private static int closedSides(BlockState state) {
        if (state.getLightDampening() >= 15) {
            return VoxelKind.ALL_CLOSED;
        }

        if (!state.canOcclude() || !state.useShapeForLightOcclusion()) {
            return 0;
        }

        int sides = 0;

        for (Direction side : Direction.values()) {
            if (Shapes.faceShapeOccludes(state.getFaceOcclusionShape(side), Shapes.empty())) {
                sides |= 1 << side.ordinal();
            }
        }

        return sides;
    }
}
