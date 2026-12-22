package com.thenathe.vibrancyvulkanized.ambient

import it.unimi.dsi.fastutil.objects.Object2CharOpenHashMap

/** A block light as the bounce solver sees it: where it is in its block, how far it reaches and what colour it has. */
data class VoxelLight(
    val red: Float,
    val green: Float,
    val blue: Float,
    val radius: Float,
    val offsetX: Float,
    val offsetY: Float,
    val offsetZ: Float
)

/** What light does at a block. Colours are 0xRRGGBB. */
data class VoxelKind(
    /** One bit per [Face], set where the block closes that side of its space for the game's light. */
    val closedToLight: Int = 0,
    /** The same for rays. Leaves let the game's light through but are a surface like any other. */
    val closedToRays: Int = closedToLight,
    /** Light level lost on the way through, beyond the one that every block costs. */
    val dampening: Int = 0,
    val emission: Int = 0,
    /** How much of each colour the surface reflects. */
    val albedo: Int = 0,
    /** What light passing through is multiplied by. */
    val tint: Int = 0xFFFFFF,
    /** Colour of a glow without a light of its own, black for none. */
    val glow: Int = 0,
    val light: VoxelLight? = null,
    val isAir: Boolean = false
) {
    companion object {
        val AIR = VoxelKind(isAir = true)
        const val ALL_CLOSED = 0x3F
    }
}

/** The sides of a block, in the order of the game's directions. The opposite of a side is the same number with the last bit flipped. */
object Face {
    const val DOWN = 0
    const val UP = 1
    const val NORTH = 2
    const val SOUTH = 3
    const val WEST = 4
    const val EAST = 5
    const val COUNT = 6

    @JvmField
    val x = intArrayOf(0, 0, 0, 0, -1, 1)
    @JvmField
    val y = intArrayOf(-1, 1, 0, 0, 0, 0)
    @JvmField
    val z = intArrayOf(0, 0, -1, 1, 0, 0)
}

/** Numbers for all kinds in use. There are far fewer of them than block states. Only used by one thread. */
class VoxelKinds {
    companion object {
        const val AIR = '\u0000'
    }

    private val ids = Object2CharOpenHashMap<VoxelKind>()
    private val kinds = ArrayList<VoxelKind>()

    var closedToLight = ByteArray(256)
        private set
    /** Bit 6 is set for kinds with a tint. */
    var closedToRays = ByteArray(256)
        private set
    var dampening = ByteArray(256)
        private set
    var emission = ByteArray(256)
        private set

    init {
        idOf(VoxelKind.AIR)
    }

    fun idOf(kind: VoxelKind): Char {
        if (ids.containsKey(kind)) {
            return ids.getChar(kind)
        }

        val index = kinds.size
        check(index <= Char.MAX_VALUE.code) { "Too many kinds of blocks" }

        if (index == closedToLight.size) {
            closedToLight = closedToLight.copyOf(index * 2)
            closedToRays = closedToRays.copyOf(index * 2)
            dampening = dampening.copyOf(index * 2)
            emission = emission.copyOf(index * 2)
        }

        kinds.add(kind)
        closedToLight[index] = kind.closedToLight.toByte()
        closedToRays[index] = (kind.closedToRays or if (kind.tint != 0xFFFFFF) VoxelGrid.TINTED else 0).toByte()
        dampening[index] = kind.dampening.toByte()
        emission[index] = kind.emission.toByte()
        ids.put(kind, index.toChar())
        return index.toChar()
    }

    operator fun get(id: Char): VoxelKind = kinds[id.code]
}

/** The blocks and the sky light of one section. Immutable. Cells are numbered y, z, x like the game's light data. */
class VoxelSection(
    /** Null if all blocks are [uniformKind]. */
    private val kinds: CharArray?,
    private val uniformKind: Char,
    /** Levels from 0 to 15, null if all are [uniformSky]. */
    private val sky: ByteArray?,
    private val uniformSky: Byte
) {
    companion object {
        fun index(x: Int, y: Int, z: Int) = (y shl 8) or (z shl 4) or x

        /** Drops whatever turns out to be the same everywhere. */
        fun of(kinds: CharArray, sky: ByteArray) = VoxelSection(
            kinds.takeIf { all -> all.any { it != all[0] } },
            kinds[0],
            sky.takeIf { all -> all.any { it != all[0] } },
            sky[0]
        )
    }

    val isAllAir: Boolean
        get() = kinds == null && uniformKind == VoxelKinds.AIR

    fun kindAt(index: Int) = kinds?.get(index) ?: uniformKind

    fun skyAt(index: Int) = sky?.get(index) ?: uniformSky

    fun hasSameBlocks(other: VoxelSection) = uniformKind == other.uniformKind && kinds.contentEquals(other.kinds)

    fun hasSameSky(other: VoxelSection) = uniformSky == other.uniformSky && sky.contentEquals(other.sky)

    /** The cells that hold a kind for which [test] is true. */
    fun find(test: (Char) -> Boolean): IntArray {
        if (kinds == null) {
            return if (test(uniformKind)) IntArray(4096) { it } else IntArray(0)
        }

        val found = it.unimi.dsi.fastutil.ints.IntArrayList()
        var last = kinds[0]
        var isWanted = test(last)

        for (index in kinds.indices) {
            if (kinds[index] != last) {
                last = kinds[index]
                isWanted = test(last)
            }

            if (isWanted) {
                found.add(index)
            }
        }

        return found.toIntArray()
    }
}
