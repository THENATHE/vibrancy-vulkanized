package com.thenathe.vibrancyvulkanized.ambient

/**
 * A section and everything next to it as one cube of blocks, so that solvers can walk through it without looking sections
 * up. Coordinates go from 0 to 47, the section in the middle starts at 16. Reused for one section after the other.
 */
class VoxelGrid(private val kinds: VoxelKinds) {
    companion object {
        const val SIZE = 48
        const val CELLS = SIZE * SIZE * SIZE
        const val ORIGIN = 16

        /** In [closedToRays]: light changes its colour in here. */
        const val TINTED = 0x40

        fun index(x: Int, y: Int, z: Int) = (y * SIZE + z) * SIZE + x

        /** How far away in the arrays the block on each side is. */
        @JvmField
        val step = findSteps()

        /** Which of the 27 sections a cell is in, numbered y, z, x. */
        @JvmField
        val sectionOf = findSections()
        /** Where it is in that section, see [VoxelSection.index]. */
        @JvmField
        val cellOf = findCells()

        // Functions of their own, as the compiler loses the loop counters of arrays filled in a static initializer.
        private fun findSteps() = IntArray(Face.COUNT) { index(Face.x[it], Face.y[it], Face.z[it]) }

        private fun x(index: Int) = index % SIZE

        private fun y(index: Int) = index / (SIZE * SIZE)

        private fun z(index: Int) = index / SIZE % SIZE

        private fun findSections() = ByteArray(CELLS) {
            ((y(it) shr 4) * 9 + (z(it) shr 4) * 3 + (x(it) shr 4)).toByte()
        }

        private fun findCells() = ShortArray(CELLS) {
            VoxelSection.index(x(it) and 15, y(it) and 15, z(it) and 15).toShort()
        }
    }

    @JvmField
    val kind = CharArray(CELLS)
    @JvmField
    val closedToLight = ByteArray(CELLS)
    @JvmField
    val closedToRays = ByteArray(CELLS)
    @JvmField
    val sky = ByteArray(CELLS)

    /** [sections] are the 27 around the one to solve, numbered y, z, x. Missing ones count as dark air. */
    fun load(sections: Array<VoxelSection?>) {
        val lightMasks = kinds.closedToLight
        val rayMasks = kinds.closedToRays

        for (index in 0 until CELLS) {
            val section = sections[sectionOf[index].toInt()]

            if (section == null) {
                kind[index] = VoxelKinds.AIR
                closedToLight[index] = 0
                closedToRays[index] = 0
                sky[index] = 0
                continue
            }

            val cell = cellOf[index].toInt()
            val id = section.kindAt(cell)
            kind[index] = id
            closedToLight[index] = lightMasks[id.code]
            closedToRays[index] = rayMasks[id.code]
            sky[index] = section.skyAt(cell)
        }
    }

    fun kindAt(index: Int) = kinds[kind[index]]

    fun emissionAt(index: Int) = kinds.emission[kind[index].code].toInt()

    fun dampeningAt(index: Int) = kinds.dampening[kind[index].code].toInt()
}

/** Whether something between a block and the one on side [face] of it is in the way. */
@Suppress("NOTHING_TO_INLINE")
inline fun ByteArray.isClosed(index: Int, face: Int) =
    ((this[index].toInt() shr face) or (this[index + VoxelGrid.step[face]].toInt() shr (face xor 1))) and 1 != 0

@Suppress("NOTHING_TO_INLINE")
inline fun ByteArray.isSolid(index: Int) = this[index].toInt() and VoxelKind.ALL_CLOSED == VoxelKind.ALL_CLOSED
