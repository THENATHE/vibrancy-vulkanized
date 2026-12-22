package com.thenathe.vibrancyvulkanized.ambient

import it.unimi.dsi.fastutil.ints.IntArrayList

/**
 * The game's light levels, spread again with round falloffs.
 *
 * The game counts steps from block to block, never diagonally, so its light ends in a diamond. Here light also goes
 * diagonally, by the length of the way, which makes circles. Around walls it still has to go the long way, and nothing
 * gets through where the game's light doesn't. Steps cost a bit more than the game's one level. That makes the pool of light
 * around a lamp as large as the game's: narrower along the axes, wider between them.
 */
class RoundLight(private val grid: VoxelGrid) {
    companion object {
        const val SIZE = AmbientTile.SIZE
        const val CELLS = SIZE * SIZE * SIZE

        /** Where the result starts in the grid. */
        private const val FIRST = VoxelGrid.ORIGIN - AmbientTile.MARGIN

        /** Levels are counted in hundredths. */
        const val UNITS = 100

        /**
         * What a step along an axis costs. At one level the lit part of a floor would be a third larger than the game's, with
         * this it is as large, and as bright on average.
         */
        const val STEP = 115

        private const val MAX_LEVEL = 15 * UNITS
        private const val BUCKET = 64
        /** Everything the result can depend on is within this many blocks of the section, at 15 levels and [STEP] each. */
        private const val REACH = 15

        private class Move(val offset: Int, val cost: Int, val ways: Array<IntArray>)

        /** All 26 ways to leave a block. [Move.ways] are the sides to go through one after the other. */
        private val moves = buildList {
            for (dy in -1..1) {
                for (dz in -1..1) {
                    for (dx in -1..1) {
                        val faces = buildList {
                            if (dy != 0) add(if (dy < 0) Face.DOWN else Face.UP)
                            if (dz != 0) add(if (dz < 0) Face.NORTH else Face.SOUTH)
                            if (dx != 0) add(if (dx < 0) Face.WEST else Face.EAST)
                        }

                        if (faces.isNotEmpty()) {
                            val length = kotlin.math.sqrt(faces.size.toDouble())
                            add(Move(VoxelGrid.index(dx, dy, dz), (STEP * length).toInt(), orders(faces).map { it.toIntArray() }.toTypedArray()))
                        }
                    }
                }
            }
        }.toTypedArray()

        private fun orders(faces: List<Int>): List<List<Int>> =
            if (faces.size == 1) listOf(faces) else faces.flatMap { first -> orders(faces - first).map { listOf(first) + it } }

        fun index(x: Int, y: Int, z: Int) = (y * SIZE + z) * SIZE + x
    }

    private val levels = IntArray(VoxelGrid.CELLS)
    private val buckets = Array(MAX_LEVEL / BUCKET + 1) { IntArrayList() }

    /**
     * Fills [out] with the block light from 0 to 255 of the section and the blocks around it. Solid blocks get 0, they have no
     * light of their own.
     */
    fun solveBlockLight(out: ByteArray) {
        levels.fill(0)
        val range = (VoxelGrid.ORIGIN - REACH) until (VoxelGrid.ORIGIN + 16 + REACH)

        for (y in range) {
            for (z in range) {
                var index = VoxelGrid.index(range.first, y, z)

                for (x in range) {
                    val emission = grid.emissionAt(index)

                    if (emission > 0) {
                        start(index, emission * UNITS)
                    }

                    index++
                }
            }
        }

        spread()
        write(out)
    }

    /** The same for sky light, which starts wherever the game has it at full strength. */
    fun solveSkyLight(out: ByteArray) {
        levels.fill(0)
        val range = (VoxelGrid.ORIGIN - REACH) until (VoxelGrid.ORIGIN + 16 + REACH)

        for (y in range) {
            for (z in range) {
                var index = VoxelGrid.index(range.first, y, z)

                for (x in range) {
                    if (grid.sky[index] >= 15) {
                        if (isEdgeOfSky(index)) {
                            start(index, MAX_LEVEL)
                        } else {
                            levels[index] = MAX_LEVEL
                        }
                    }

                    index++
                }
            }
        }

        spread()
        write(out)
    }

    private fun isEdgeOfSky(index: Int): Boolean {
        for (face in 0 until Face.COUNT) {
            if (grid.sky[index + VoxelGrid.step[face]] < 15 && !grid.closedToLight.isClosed(index, face)) {
                return true
            }
        }

        return false
    }

    private fun start(index: Int, level: Int) {
        levels[index] = level
        buckets[level / BUCKET].add(index)
    }

    /** From bright to dark. No step costs less than a bucket is wide, so a bucket is never added to while it is emptied. */
    private fun spread() {
        val closed = grid.closedToLight

        for (bucket in buckets.indices.reversed()) {
            val cells = buckets[bucket]

            for (i in 0 until cells.size) {
                val index = cells.getInt(i)
                val level = levels[index]

                if (level / BUCKET != bucket) {
                    continue // has become brighter since
                }

                // light only gets into a solid block by starting there, and leaves it on every side
                val isLamp = closed.isSolid(index)

                for (move in moves) {
                    val target = index + move.offset

                    if (closed.isSolid(target)) {
                        continue
                    }

                    val reached = level - move.cost - grid.dampeningAt(target) * UNITS

                    if (reached > levels[target] && isUseful(target, reached) && move.ways.any { isOpen(closed, index, it, isLamp) }) {
                        levels[target] = reached
                        buckets[reached / BUCKET].add(target)
                    }
                }
            }

            cells.clear()
        }
    }

    private fun isOpen(closed: ByteArray, from: Int, way: IntArray, isLamp: Boolean): Boolean {
        var index = from

        for (i in way.indices) {
            val face = way[i]

            if (i == 0 && isLamp) {
                if (closed[index + VoxelGrid.step[face]].toInt() shr (face xor 1) and 1 != 0) {
                    return false
                }
            } else if (closed.isClosed(index, face)) {
                return false
            }

            index += VoxelGrid.step[face]
        }

        return true
    }

    /** Whether light can still get from here to where the result is read. */
    private fun isUseful(index: Int, level: Int): Boolean {
        val x = index % VoxelGrid.SIZE
        val z = index / VoxelGrid.SIZE % VoxelGrid.SIZE
        val y = index / (VoxelGrid.SIZE * VoxelGrid.SIZE)
        val distance = maxOf(outside(x), outside(y), outside(z))
        return distance <= REACH && level > distance * STEP
    }

    /** How far a coordinate is from the blocks that [write] reads. */
    private fun outside(coordinate: Int) =
        maxOf(FIRST - 1 - coordinate, coordinate - (FIRST + SIZE), 0)

    /** Each block is blended with the ones it is open to. That rounds off the tips of lights and the seams between them. */
    private fun write(out: ByteArray) {
        val closed = grid.closedToLight
        var target = 0

        for (y in 0 until SIZE) {
            for (z in 0 until SIZE) {
                var index = VoxelGrid.index(FIRST, FIRST + y, FIRST + z)

                for (x in 0 until SIZE) {
                    if (closed.isSolid(index)) {
                        out[target] = 0
                    } else {
                        var sum = levels[index] * 2
                        var weight = 2

                        for (face in 0 until Face.COUNT) {
                            if (!closed.isClosed(index, face)) {
                                sum += levels[index + VoxelGrid.step[face]]
                                weight++
                            }
                        }

                        out[target] = (sum * 255 / (weight * MAX_LEVEL)).toByte()
                    }

                    index++
                    target++
                }
            }
        }
    }
}
