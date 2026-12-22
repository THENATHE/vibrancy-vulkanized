package com.thenathe.vibrancyvulkanized.render

import net.caffeinemc.mods.sodium.client.model.light.data.LightDataAccess
import java.util.Arrays
import kotlin.math.floor
import kotlin.math.max

/**
 * The game's light levels around one section, evened out so that light falls off in curves and not in straight steps. Only
 * read while a section's mesh is built, what the game itself sees as the light level is never touched.
 *
 * Every block is averaged with the ones around it that light can get to from there, so nothing shines through walls. Like
 * Sodium's own light data this covers two blocks around the section. Averages exist for one block around it, which is all
 * that its vertices need, and come out the same for both sections at a border.
 */
class SmoothedLight(private val levels: Levels) {
    /** Packed like in [LightDataAccess]. */
    fun interface Levels {
        fun get(x: Int, y: Int, z: Int): Int
    }

    companion object {
        private const val SIZE = 18
        private const val IS_KNOWN = 1 shl 31

        fun blocksLight(word: Int) = LightDataAccess.unpackFO(word) && LightDataAccess.unpackLU(word) == 0

        fun blockLight(coords: Int) = coords and 0xFF

        fun skyLight(coords: Int) = coords ushr 16 and 0xFF
    }

    private val smoothed = IntArray(SIZE * SIZE * SIZE)
    private val isOpen = BooleanArray(27)
    private var isUsed = false
    private var minX = 0
    private var minY = 0
    private var minZ = 0

    fun reset(originX: Int, originY: Int, originZ: Int) {
        minX = originX - 1
        minY = originY - 1
        minZ = originZ - 1

        if (isUsed) {
            Arrays.fill(smoothed, 0)
            isUsed = false
        }
    }

    fun isOpen(x: Int, y: Int, z: Int) = !blocksLight(levels.get(x, y, z))

    /** The average at a block, from 0 to 240 for each kind of light like all light coordinates. The block has to be open. */
    fun at(x: Int, y: Int, z: Int): Int {
        val index = ((z - minZ) * SIZE + (y - minY)) * SIZE + (x - minX)
        val known = smoothed[index]

        if (known != 0) {
            return known and IS_KNOWN.inv()
        }

        val average = average(x, y, z)
        smoothed[index] = average or IS_KNOWN
        isUsed = true
        return average
    }

    private fun average(x: Int, y: Int, z: Int): Int {
        for (i in 0 until 27) {
            isOpen[i] = isOpen(x + i % 3 - 1, y + i / 3 % 3 - 1, z + i / 9 - 1)
        }

        var block = 0
        var sky = 0
        var total = 0

        for (dz in -1..1) {
            for (dy in -1..1) {
                for (dx in -1..1) {
                    if (!isReachable(dx, dy, dz) { a, b, c -> isOpen[(c + 1) * 9 + (b + 1) * 3 + a + 1] }) {
                        continue
                    }

                    val weight = (2 - dx * dx) * (2 - dy * dy) * (2 - dz * dz)
                    val word = levels.get(x + dx, y + dy, z + dz)
                    val isEmissive = LightDataAccess.unpackEM(word)

                    block += weight * if (isEmissive) 15 else max(LightDataAccess.unpackBL(word), LightDataAccess.unpackLU(word))
                    sky += weight * if (isEmissive) 15 else LightDataAccess.unpackSL(word)
                    total += weight
                }
            }
        }

        return (sky * 16 / total shl 16) or (block * 16 / total)
    }

    /**
     * Light at any point, blended between the blocks around it. Only those count that light reaches from [seedX], [seedY],
     * [seedZ], the open block that the point belongs to.
     */
    fun sample(seedX: Int, seedY: Int, seedZ: Int, x: Float, y: Float, z: Float): Int {
        val baseX = floor(x - 0.5f).toInt()
        val baseY = floor(y - 0.5f).toInt()
        val baseZ = floor(z - 0.5f).toInt()
        val fractionX = x - 0.5f - baseX
        val fractionY = y - 0.5f - baseY
        val fractionZ = z - 0.5f - baseZ
        var block = 0f
        var sky = 0f
        var total = 0f

        for (corner in 0 until 8) {
            val offsetX = corner and 1
            val offsetY = corner shr 1 and 1
            val offsetZ = corner shr 2
            val weight = (if (offsetX == 1) fractionX else 1 - fractionX) *
                (if (offsetY == 1) fractionY else 1 - fractionY) *
                (if (offsetZ == 1) fractionZ else 1 - fractionZ)
            val dx = baseX + offsetX - seedX
            val dy = baseY + offsetY - seedY
            val dz = baseZ + offsetZ - seedZ

            if (weight < 1e-3f || dx !in -1..1 || dy !in -1..1 || dz !in -1..1) {
                continue
            }

            if (isReachable(dx, dy, dz) { a, b, c -> isOpen(seedX + a, seedY + b, seedZ + c) }) {
                val light = at(seedX + dx, seedY + dy, seedZ + dz)
                block += weight * blockLight(light)
                sky += weight * skyLight(light)
                total += weight
            }
        }

        return if (total == 0f) at(seedX, seedY, seedZ) else ((sky / total + 0.5f).toInt() shl 16) or (block / total + 0.5f).toInt()
    }

    /** Whether there is a way of open blocks from the middle that never leaves the box towards the neighbour. */
    private inline fun isReachable(dx: Int, dy: Int, dz: Int, isOpen: (Int, Int, Int) -> Boolean): Boolean {
        if (dx == 0 && dy == 0 && dz == 0) {
            return true
        }

        if (!isOpen(dx, dy, dz)) {
            return false
        }

        val overX = dx != 0 && isOpen(dx, 0, 0)
        val overY = dy != 0 && isOpen(0, dy, 0)
        val overZ = dz != 0 && isOpen(0, 0, dz)

        if (dx * dx + dy * dy + dz * dz < 3) {
            return overX || overY || overZ
        }

        return ((overX || overY) && isOpen(dx, dy, 0)) ||
            ((overX || overZ) && isOpen(dx, 0, dz)) ||
            ((overY || overZ) && isOpen(0, dy, dz))
    }
}
