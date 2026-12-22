package com.thenathe.vibrancyvulkanized.ambient;

/**
 * What light does at a block. Colours are 0xRRGGBB.
 *
 * @param closedToLight one bit per {@link Face}, set where the block closes that side of its space for the game's light
 * @param closedToRays the same for rays. Leaves let the game's light through but are a surface like any other
 * @param dampening light level lost on the way through, beyond the one that every block costs
 * @param albedo how much of each colour the surface reflects
 * @param tint what light passing through is multiplied by
 * @param glow colour of a glow without a light of its own, black for none
 * @param light null if the block has none
 */
record VoxelKind(
        int closedToLight,
        int closedToRays,
        int dampening,
        int emission,
        int albedo,
        int tint,
        int glow,
        VoxelLight light,
        boolean isAir
) {
    static final int ALL_CLOSED = 0x3F;
    static final int NO_TINT = 0xFFFFFF;

    static final VoxelKind AIR = new VoxelKind(0, 0, 0, 0, 0, NO_TINT, 0, null, true);

    VoxelKind(int closedToLight, int closedToRays, int dampening, int emission, int albedo, int tint, int glow, VoxelLight light) {
        this(closedToLight, closedToRays, dampening, emission, albedo, tint, glow, light, false);
    }
}
