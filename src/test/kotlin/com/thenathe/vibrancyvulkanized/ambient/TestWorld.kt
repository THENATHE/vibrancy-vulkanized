package com.thenathe.vibrancyvulkanized.ambient

import net.minecraft.core.SectionPos
import kotlin.math.floor

/** A few sections of made-up blocks, solved the way the mod does it. Coordinates are absolute. */
class TestWorld(private val sectionsX: IntRange = -2..2, private val sectionsY: IntRange = -2..2, private val sectionsZ: IntRange = -2..2) {
    companion object {
        val STONE = VoxelKind(VoxelKind.ALL_CLOSED, albedo = 0x808080)
        val RED = VoxelKind(VoxelKind.ALL_CLOSED, albedo = 0xFF0000)
        val TORCH = VoxelKind(emission = 14)
        val LAMP = VoxelKind(emission = 14, light = VoxelLight(1f, 1f, 1f, 15f, 0.5f, 0.5f, 0.5f))
        /** Like a slab: only its lower side is closed, and light doesn't get through that. */
        val SLAB = VoxelKind(1 shl Face.DOWN, albedo = 0x808080)
    }

    val solver = AmbientSolver(sectionsY)
    private val blocks = HashMap<Triple<Int, Int, Int>, VoxelKind>()
    private var skyLevel: (Int, Int, Int) -> Int = { _, _, _ -> 0 }
    private val levels = HashMap<Long, ByteArray>()
    private val bounce = HashMap<Long, ByteArray>()
    val results = ArrayList<Long>()

    fun set(x: Int, y: Int, z: Int, kind: VoxelKind) {
        blocks[Triple(x, y, z)] = kind
    }

    fun fill(x: IntRange, y: IntRange, z: IntRange, kind: VoxelKind) {
        for (blockX in x) for (blockY in y) for (blockZ in z) set(blockX, blockY, blockZ, kind)
    }

    fun setSky(level: (Int, Int, Int) -> Int) {
        skyLevel = level
    }

    fun put(sectionX: Int, sectionY: Int, sectionZ: Int) {
        val kinds = CharArray(4096)
        val sky = ByteArray(4096)

        for (cell in 0 until 4096) {
            val x = sectionX * 16 + (cell and 15)
            val y = sectionY * 16 + (cell shr 8)
            val z = sectionZ * 16 + (cell shr 4 and 15)
            kinds[cell] = solver.kinds.idOf(blocks[Triple(x, y, z)] ?: VoxelKind.AIR)
            sky[cell] = skyLevel(x, y, z).toByte()
        }

        solver.put(SectionPos.asLong(sectionX, sectionY, sectionZ), VoxelSection.of(kinds, sky))
    }

    fun putAll() {
        for (x in sectionsX) for (y in sectionsY) for (z in sectionsZ) put(x, y, z)
    }

    fun solve(smooth: Boolean = true, bounce: Boolean = false, sun: VoxelSun? = null) {
        solver.setOptions(AmbientOptions(smooth, bounce, 1f, 1f, sun))
        settle()
    }

    fun settle() {
        results.clear()

        do {
            val result = solver.step()

            if (result != null) {
                result.levels?.let { levels[result.section] = it }
                result.bounce?.let { this.bounce[result.section] = it }
                results.add(result.section)
            }
        } while (!solver.isIdle)
    }

    /** Levels from 0 to 15. */
    fun blockLight(x: Int, y: Int, z: Int) = read(levels, x, y, z, 0) * 15

    fun skyLight(x: Int, y: Int, z: Int) = read(levels, x, y, z, 1) * 15

    fun bounce(x: Int, y: Int, z: Int, channel: Int = 0) = read(bounce, x, y, z, channel) * AmbientSolver.MAX_BOUNCE

    /** Sections of nothing but air have no tile. What is on the ground at their bottom is in the one below. */
    private fun read(tiles: Map<Long, ByteArray>, x: Int, y: Int, z: Int, channel: Int): Float {
        val sectionX = floor(x / 16f).toInt()
        val sectionY = floor(y / 16f).toInt()
        val sectionZ = floor(z / 16f).toInt()
        val hasTile = tiles.containsKey(SectionPos.asLong(sectionX, sectionY, sectionZ))
        return readFrom(tiles, sectionX, if (hasTile || y % 16 != 0) sectionY else sectionY - 1, sectionZ, x, y, z, channel)
    }

    /** Reads a block from the tile of another section, which has it if it is next to that section. */
    fun blockLightFrom(sectionX: Int, sectionY: Int, sectionZ: Int, x: Int, y: Int, z: Int) =
        readFrom(levels, sectionX, sectionY, sectionZ, x, y, z, 0) * 15

    fun bounceFrom(sectionX: Int, sectionY: Int, sectionZ: Int, x: Int, y: Int, z: Int) =
        readFrom(bounce, sectionX, sectionY, sectionZ, x, y, z, 0) * AmbientSolver.MAX_BOUNCE

    private fun readFrom(tiles: Map<Long, ByteArray>, sectionX: Int, sectionY: Int, sectionZ: Int, x: Int, y: Int, z: Int, channel: Int): Float {
        val tile = tiles[SectionPos.asLong(sectionX, sectionY, sectionZ)] ?: return 0f
        val index = AmbientTile.index(x - sectionX * 16 + AmbientTile.MARGIN, y - sectionY * 16 + AmbientTile.MARGIN, z - sectionZ * 16 + AmbientTile.MARGIN)
        return (tile[index + channel].toInt() and 0xFF) / 255f
    }
}
