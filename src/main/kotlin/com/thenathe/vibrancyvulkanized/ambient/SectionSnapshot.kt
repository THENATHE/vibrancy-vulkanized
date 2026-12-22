package com.thenathe.vibrancyvulkanized.ambient

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.SectionPos
import net.minecraft.world.level.EmptyBlockGetter
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.block.BeaconBeamBlock
import net.minecraft.world.level.block.LeavesBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.PalettedContainer
import net.minecraft.world.phys.shapes.Shapes
import net.typho.vibrancy.BlockLightType
import java.util.IdentityHashMap

/**
 * What a section looked like at one moment, taken on the render thread for the worker to unpack. Everything that is read
 * from the level is copied.
 */
class SectionSnapshot private constructor(
    /** Null if there is only air. */
    private val states: PalettedContainer<BlockState>?,
    private val sky: ByteArray?,
    private val uniformSky: Byte
) {
    companion object {
        fun take(level: ClientLevel, pos: SectionPos): SectionSnapshot {
            val chunk = level.getChunk(pos.x, pos.z)
            val yIndex = chunk.getSectionIndexFromSectionY(pos.y)
            val section = if (yIndex in chunk.sections.indices) chunk.getSection(yIndex) else null
            val states = if (section == null || section.hasOnlyAir()) null else section.states.copy()

            if (!level.dimensionType().hasSkyLight()) {
                return SectionSnapshot(states, null, 0)
            }

            val listener = level.lightEngine.getLayerListener(LightLayer.SKY)
            val layer = listener.getDataLayerData(pos)
            val sky = ByteArray(4096)
            val cursor = BlockPos.MutableBlockPos()

            for (cell in 0 until 4096) {
                val x = cell and 15
                val y = cell shr 8
                val z = cell shr 4 and 15

                sky[cell] = when {
                    layer != null -> layer.get(x, y, z).toByte()
                    // without data of its own a section continues the lowest layer above it
                    y == 0 -> listener.getLightValue(cursor.set(pos.minBlockX() + x, pos.minBlockY(), pos.minBlockZ() + z)).toByte()
                    else -> sky[cell and 0xFF]
                }
            }

            return if (sky.all { it == sky[0] }) SectionSnapshot(states, null, sky[0]) else SectionSnapshot(states, sky, 0)
        }
    }

    fun unpack(reader: BlockKindReader): VoxelSection {
        if (states == null) {
            return VoxelSection(null, VoxelKinds.AIR, sky, uniformSky)
        }

        var last: BlockState? = null
        var id = VoxelKinds.AIR
        val kinds = CharArray(4096) { cell ->
            val state = states.get(cell and 15, cell shr 8, cell shr 4 and 15)

            if (state !== last) {
                last = state
                id = reader.idOf(state)
            }

            id
        }

        return VoxelSection.of(kinds, sky ?: ByteArray(4096) { uniformSky })
    }
}

/** Finds the [VoxelKind] of block states. Holds on to the light data of the time it was made. */
class BlockKindReader(private val kinds: VoxelKinds) {
    private val raytraced = BlockLightType.Raytraced.registry
    private val subtle = BlockLightType.Subtle.registry
    private val known = IdentityHashMap<BlockState, Char>()

    fun idOf(state: BlockState): Char = known.getOrPut(state) { kinds.idOf(read(state)) }

    private fun read(state: BlockState): VoxelKind {
        if (state.isAir) {
            return VoxelKind.AIR
        }

        val closedToLight = closedSides(state)
        val block = state.block

        return VoxelKind(
            closedToLight,
            if (block is LeavesBlock) VoxelKind.ALL_CLOSED else closedToLight,
            if (closedToLight == VoxelKind.ALL_CLOSED) 0 else (state.lightDampening - 1).coerceAtLeast(0),
            state.lightEmission,
            surfaceColor(state),
            if (block is BeaconBeamBlock) block.color and 0xFFFFFF else 0xFFFFFF,
            (subtle[state]?.color ?: 0) and 0xFFFFFF,
            raytraced[state]?.let {
                VoxelLight(it.color.x(), it.color.y(), it.color.z(), it.radius, it.offset.x(), it.offset.y(), it.offset.z())
            }
        )
    }

    /** Colours on maps are stronger than the textures they stand for. */
    private fun surfaceColor(state: BlockState): Int {
        val color = state.getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).col
        val red = color shr 16 and 0xFF
        val green = color shr 8 and 0xFF
        val blue = color and 0xFF
        val grey = (red * 0.3f + green * 0.59f + blue * 0.11f) * 0.4f

        return ((red * 0.6f + grey).toInt() shl 16) or ((green * 0.6f + grey).toInt() shl 8) or (blue * 0.6f + grey).toInt()
    }

    /** The same rules as in the game's light engine, one side at a time. */
    private fun closedSides(state: BlockState): Int {
        if (state.lightDampening >= 15) {
            return VoxelKind.ALL_CLOSED
        }

        if (!state.canOcclude() || !state.useShapeForLightOcclusion()) {
            return 0
        }

        return Direction.entries.fold(0) { sides, side ->
            if (Shapes.faceShapeOccludes(state.getFaceOcclusionShape(side), Shapes.empty())) sides or (1 shl side.ordinal) else sides
        }
    }
}
