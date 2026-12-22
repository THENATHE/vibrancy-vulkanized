package com.thenathe.vibrancyvulkanized.ambient

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Light from the sun or the moon. The direction points towards it and has length 1. */
data class VoxelSun(val x: Float, val y: Float, val z: Float, val red: Float, val green: Float, val blue: Float) {
    val isDark: Boolean
        get() = max(red, max(green, blue)) < 0.004f
}

/**
 * How much light every surface in a section sends back into the world. Surfaces belong to the open block in front of them
 * and are numbered by [Face], pointing from that block to the surface.
 */
class LitSurfaces(
    /** Per block, where its six surfaces start in [values], or -1. Null if everything is dark. */
    private val slots: ShortArray?,
    private val values: FloatArray
) {
    companion object {
        val DARK = LitSurfaces(null, FloatArray(0))
    }

    val isDark: Boolean
        get() = slots == null

    /** Index of the red value in [values], or -1 if it is dark. */
    fun find(cell: Int, face: Int): Int {
        val slot = slots?.get(cell) ?: return -1
        return if (slot < 0) -1 else (slot * Face.COUNT + face) * 3
    }

    fun value(index: Int) = values[index]

    fun isSameAs(other: LitSurfaces) = slots.contentEquals(other.slots) && values.contentEquals(other.values)
}

/**
 * Light that reaches a place after bouncing off a surface, found by following rays through the blocks around one section.
 *
 * First [light] works out how brightly the mod's lights shine on each surface, with a ray towards each light. [bounce] adds
 * what surfaces get from each other, which a sunlit floor needs to light the rest of the floor. Then [gather] looks around
 * from every block that has a surface and averages what it sees. A lit wall is seen from around a corner, but never through
 * another wall, and a corner sees less of everything than the middle of a wall does.
 *
 * All of it is worked out from scratch for each section and doesn't depend on earlier results, on the camera or on chance.
 * Two sections agree about the blocks they share.
 */
class BounceLight(private val grid: VoxelGrid) {
    companion object {
        /** The section and one block around it. */
        const val SIZE = 18
        const val CELLS = SIZE * SIZE * SIZE

        /** Blocks, short enough to stay inside of the grid from everywhere [gather] starts. */
        const val RAY_LENGTH = 13
        private const val RAYS = 96
        /** Blocks next to each other follow different rays, which [blend] averages to a picture as good as from several times as many. */
        private const val RAY_SETS = 8
        /** For the first bounce only every so many rays are followed. The second one averages over its errors. */
        private const val COARSE_STEP = 3
        /** How far the shadows of the sun are followed. */
        private const val SUN_DISTANCE = 64
        /** Brightness of the surface of a block that only glows, for its colour at full strength. */
        private const val GLOW = 0.5f

        /** The blocks that a ray from the middle of a block passes, as steps through a [VoxelGrid]. */
        private class Path(val x: Float, val y: Float, val z: Float, val faces: ByteArray)

        /** Each set is evenly spread over all directions, and so are all of them together. */
        private val paths = Array(RAY_SETS) { set -> raySet((set + 0.5f) / RAY_SETS, set * 0.9f, 1) }
        private val coarsePaths = Array(RAY_SETS) { set -> raySet((set + 0.5f) / RAY_SETS, set * 0.9f, COARSE_STEP) }

        private fun raySet(offset: Float, turn: Float, step: Int): Array<Path> {
            val count = RAYS / step

            return Array(count) {
                val y = 1 - 2 * (it + offset) / count
                val radius = sqrt(1 - y * y)
                val angle = (it * PI * (3 - sqrt(5.0))).toFloat() + turn
                path(cos(angle) * radius, y, sin(angle) * radius, RAY_LENGTH.toFloat())
            }
        }

        /** Depends on the place in the world, as sections have an even size. */
        private fun raySet(x: Int, y: Int, z: Int) = (x and 1) or (y and 1 shl 1) or (z and 1 shl 2)

        private fun path(x: Float, y: Float, z: Float, length: Float): Path {
            val faces = ArrayList<Byte>()
            follow(0.5f, 0.5f, 0.5f, x, y, z, length) { faces.add(it.toByte()); true }
            return Path(x, y, z, faces.toByteArray())
        }

        /** Calls [enter] with the side that a ray leaves each block through, until that returns false or the ray ends. */
        private inline fun follow(x: Float, y: Float, z: Float, dx: Float, dy: Float, dz: Float, length: Float, enter: (Int) -> Boolean) {
            val stepX = if (dx == 0f) Float.POSITIVE_INFINITY else abs(1 / dx)
            val stepY = if (dy == 0f) Float.POSITIVE_INFINITY else abs(1 / dy)
            val stepZ = if (dz == 0f) Float.POSITIVE_INFINITY else abs(1 / dz)
            var nextX = if (dx == 0f) stepX else (if (dx > 0) floor(x) + 1 - x else x - floor(x)) * stepX
            var nextY = if (dy == 0f) stepY else (if (dy > 0) floor(y) + 1 - y else y - floor(y)) * stepY
            var nextZ = if (dz == 0f) stepZ else (if (dz > 0) floor(z) + 1 - z else z - floor(z)) * stepZ

            while (min(nextX, min(nextY, nextZ)) < length) {
                val face: Int

                if (nextX <= nextY && nextX <= nextZ) {
                    face = if (dx > 0) Face.EAST else Face.WEST
                    nextX += stepX
                } else if (nextY <= nextZ) {
                    face = if (dy > 0) Face.UP else Face.DOWN
                    nextY += stepY
                } else {
                    face = if (dz > 0) Face.SOUTH else Face.NORTH
                    nextZ += stepZ
                }

                if (!enter(face)) {
                    return
                }
            }
        }
    }

    /** Looks up blocks outside of the grid, for the shadows of the sun. */
    fun interface FarBlocks {
        /** Closed sides of the block, in coordinates relative to the section in the middle. */
        fun closedToRays(x: Int, y: Int, z: Int): Int
    }

    private val slots = ShortArray(4096)
    private var values = FloatArray(4096)
    private var used = 0
    private val tint = FloatArray(3)
    private var sunPath: Path? = null
    private var glowStrength = GLOW

    /** [lights] are in blocks relative to the section in the middle, and only have to include those that reach it. */
    fun light(lights: List<PlacedLight>, sun: VoxelSun?, glowBrightness: Float, far: FarBlocks): LitSurfaces {
        glowStrength = GLOW * glowBrightness
        slots.fill(-1)
        used = 0

        val near = lights.filter { it.reachesSection() }
        val sunlight = sun?.takeUnless { it.isDark }

        if (sunlight != null && sunPath?.let { it.x != sunlight.x || it.y != sunlight.y || it.z != sunlight.z } != false) {
            sunPath = path(sunlight.x, sunlight.y, sunlight.z, SUN_DISTANCE.toFloat())
        }

        for (cell in 0 until 4096) {
            val x = cell and 15
            val y = cell shr 8
            val z = cell shr 4 and 15
            val index = VoxelGrid.index(VoxelGrid.ORIGIN + x, VoxelGrid.ORIGIN + y, VoxelGrid.ORIGIN + z)

            if (!grid.closedToRays.isSolid(index)) {
                val surfaces = surfacesAt(index)

                if (surfaces != 0) {
                    lightSurfaces(cell, index, x, y, z, surfaces, near, sunlight, far)
                }
            }
        }

        return result()
    }

    private fun result() = if (used == 0) LitSurfaces.DARK else LitSurfaces(slots.clone(), values.copyOf(used * Face.COUNT * 3))

    /** The surfaces in the middle of [direct], which are those of the 27 sections, with the light they get from all of them. */
    fun bounce(direct: Array<LitSurfaces>): LitSurfaces {
        val own = direct[13]

        if (direct.all { it.isDark }) {
            return own
        }

        slots.fill(-1)
        used = 0

        for (cell in 0 until 4096) {
            val index = VoxelGrid.index(VoxelGrid.ORIGIN + (cell and 15), VoxelGrid.ORIGIN + (cell shr 8), VoxelGrid.ORIGIN + (cell shr 4 and 15))

            if (grid.closedToRays.isSolid(index)) {
                continue
            }

            val nearby = surfacesAt(index)

            if (nearby == 0) {
                continue
            }

            lookAround(index, nearby, direct, coarsePaths[raySet(cell and 15, cell shr 8, cell shr 4 and 15)], received, 0)
            val isLit = received[0] + received[1] + received[2] > 0f

            for (face in 0 until Face.COUNT) {
                if (nearby shr face and 1 != 0) {
                    val value = own.find(cell, face)

                    if (value >= 0) {
                        addValue(cell, face, own.value(value), own.value(value + 1), own.value(value + 2))
                    }

                    if (isLit) {
                        val albedo = surfaceKind(index, face).albedo
                        addValue(cell, face, received[0] * red(albedo), received[1] * green(albedo), received[2] * blue(albedo))
                    }
                }
            }
        }

        return result()
    }

    private val received = FloatArray(3)

    private fun surfacesAt(index: Int): Int {
        var surfaces = 0

        for (face in 0 until Face.COUNT) {
            if (grid.closedToRays.isClosed(index, face)) {
                surfaces = surfaces or (1 shl face)
            }
        }

        return surfaces
    }

    /** The block whose side [face] of the block at [index] belongs to. */
    private fun surfaceKind(index: Int, face: Int) =
        grid.kindAt(if (grid.closedToRays[index].toInt() shr face and 1 != 0) index else index + VoxelGrid.step[face])

    private fun lightSurfaces(
        cell: Int,
        index: Int,
        x: Int,
        y: Int,
        z: Int,
        surfaces: Int,
        lights: List<PlacedLight>,
        sun: VoxelSun?,
        far: FarBlocks
    ) {
        for (light in lights) {
            val dx = light.x - (x + 0.5f)
            val dy = light.y - (y + 0.5f)
            val dz = light.z - (z + 0.5f)
            val radius = light.kind.radius

            if (dx * dx + dy * dy + dz * dz >= (radius + 1) * (radius + 1)) {
                continue
            }

            var isVisible = false

            for (face in 0 until Face.COUNT) {
                if (surfaces shr face and 1 == 0) {
                    continue
                }

                // from the middle of the surface, which is where its own light is worked out
                val toLightX = dx - Face.x[face] * 0.5f
                val toLightY = dy - Face.y[face] * 0.5f
                val toLightZ = dz - Face.z[face] * 0.5f
                val distance = sqrt(toLightX * toLightX + toLightY * toLightY + toLightZ * toLightZ)
                val towards = -(toLightX * Face.x[face] + toLightY * Face.y[face] + toLightZ * Face.z[face])

                if (towards <= 0 || distance >= radius) {
                    continue
                }

                if (!isVisible) {
                    if (!sees(index, x, y, z, light)) {
                        break
                    }

                    isVisible = true
                }

                // same as in block_light_surface.glsl, for a surface without highlights
                val strength = (1 - distance / radius) * towards / distance * 0.5f
                add(cell, index, face, light.kind.red * tint[0] * strength, light.kind.green * tint[1] * strength, light.kind.blue * tint[2] * strength)
            }
        }

        if (sun != null && grid.sky[index] > 0) {
            var isVisible = false

            for (face in 0 until Face.COUNT) {
                val towards = -(sun.x * Face.x[face] + sun.y * Face.y[face] + sun.z * Face.z[face])

                if (surfaces shr face and 1 == 0 || towards <= 0) {
                    continue
                }

                if (!isVisible) {
                    if (!seesSun(index, x, y, z, far)) {
                        break
                    }

                    isVisible = true
                }

                val strength = towards * grid.sky[index] / 15f
                add(cell, index, face, sun.red * tint[0] * strength, sun.green * tint[1] * strength, sun.blue * tint[2] * strength)
            }
        }

        for (face in 0 until Face.COUNT) {
            if (surfaces shr face and 1 != 0) {
                val glow = surfaceKind(index, face).glow

                if (glow != 0) {
                    addValue(cell, face, red(glow) * glowStrength, green(glow) * glowStrength, blue(glow) * glowStrength)
                }
            }
        }
    }

    private fun add(cell: Int, index: Int, face: Int, red: Float, green: Float, blue: Float) {
        val albedo = surfaceKind(index, face).albedo
        addValue(cell, face, red * red(albedo), green * green(albedo), blue * blue(albedo))
    }

    private fun addValue(cell: Int, face: Int, red: Float, green: Float, blue: Float) {
        if (slots[cell] < 0) {
            val start = used * Face.COUNT * 3

            if (start + Face.COUNT * 3 > values.size) {
                values = values.copyOf(values.size * 2)
            }

            values.fill(0f, start, start + Face.COUNT * 3)
            slots[cell] = used++.toShort()
        }

        val value = (slots[cell] * Face.COUNT + face) * 3
        values[value] += red
        values[value + 1] += green
        values[value + 2] += blue
    }

    /** Leaves the colour of the glass in between in [tint]. */
    private fun sees(start: Int, x: Int, y: Int, z: Int, light: PlacedLight): Boolean {
        tint.fill(1f)

        val dx = light.x - (x + 0.5f)
        val dy = light.y - (y + 0.5f)
        val dz = light.z - (z + 0.5f)
        val distance = sqrt(dx * dx + dy * dy + dz * dz)
        val lamp = VoxelGrid.index(
            VoxelGrid.ORIGIN + floor(light.x).toInt(),
            VoxelGrid.ORIGIN + floor(light.y).toInt(),
            VoxelGrid.ORIGIN + floor(light.z).toInt()
        )

        if (start == lamp || distance == 0f) {
            return true
        }

        var index = start
        var isFree = true

        follow(x + 0.5f, y + 0.5f, z + 0.5f, dx / distance, dy / distance, dz / distance, distance) { face ->
            val next = index + VoxelGrid.step[face]

            if (next == lamp) {
                // a lamp doesn't stand in its own light, but a wall between can
                isFree = grid.closedToRays[index].toInt() shr face and 1 == 0
                false
            } else if (grid.closedToRays.isClosed(index, face)) {
                isFree = false
                false
            } else {
                index = next
                addTint(index)
                true
            }
        }

        return isFree
    }

    private fun seesSun(start: Int, x: Int, y: Int, z: Int, far: FarBlocks): Boolean {
        tint.fill(1f)

        var index = start
        var isInside = true
        var blockX = x
        var blockY = y
        var blockZ = z
        var closed = grid.closedToRays[start].toInt()

        for (step in sunPath!!.faces) {
            val face = step.toInt()
            blockX += Face.x[face]
            blockY += Face.y[face]
            blockZ += Face.z[face]
            isInside = isInside && isInGrid(blockX) && isInGrid(blockY) && isInGrid(blockZ)

            val next = if (isInside) {
                index += VoxelGrid.step[face]
                grid.closedToRays[index].toInt()
            } else {
                far.closedToRays(blockX, blockY, blockZ)
            }

            if ((closed shr face) or (next shr (face xor 1)) and 1 != 0) {
                return false
            }

            if (isInside) {
                addTint(index)
            }

            closed = next
        }

        return true
    }

    private fun isInGrid(coordinate: Int) = coordinate in -VoxelGrid.ORIGIN until VoxelGrid.SIZE - VoxelGrid.ORIGIN

    private fun addTint(index: Int) {
        if (grid.closedToRays[index].toInt() and VoxelGrid.TINTED != 0) {
            val color = grid.kindAt(index).tint
            tint[0] *= red(color)
            tint[1] *= green(color)
            tint[2] *= blue(color)
        }
    }

    private val gathered = FloatArray(GATHER_CELLS * 3)
    private val isGathered = BooleanArray(GATHER_CELLS)

    /**
     * Fills [out] with three values per block of the section and the ones around it, and [isLit] with whether a block has any,
     * which only those next to a surface have. A value is how bright a white surface would look. [surfaces] are those of the
     * 27 sections in the grid. Returns false if all of it is dark.
     */
    fun gather(surfaces: Array<LitSurfaces>, out: FloatArray, isLit: BooleanArray): Boolean {
        out.fill(0f)
        isLit.fill(false)

        if (surfaces.all { it.isDark }) {
            return false
        }

        isGathered.fill(false)
        var cell = 0

        for (y in 0 until GATHER_SIZE) {
            for (z in 0 until GATHER_SIZE) {
                for (x in 0 until GATHER_SIZE) {
                    val index = VoxelGrid.index(FIRST + x, FIRST + y, FIRST + z)

                    if (!grid.closedToRays.isSolid(index)) {
                        val nearby = surfacesAt(index)

                        // things that don't fill their block are lit from everywhere
                        if (nearby != 0 || grid.kind[index] != VoxelKinds.AIR) {
                            lookAround(index, if (grid.kind[index] == VoxelKinds.AIR) nearby else 0, surfaces, paths[raySet(x, y, z)], gathered, cell)
                            isGathered[cell] = true
                        }
                    }

                    cell++
                }
            }
        }

        return blend(out, isLit)
    }

    private fun lookAround(start: Int, nearby: Int, surfaces: Array<LitSurfaces>, paths: Array<Path>, out: FloatArray, cell: Int) {
        var red = 0f
        var green = 0f
        var blue = 0f
        var total = 0f

        for (path in paths) {
            val weight = weight(path, nearby)

            if (weight <= 0f) {
                continue
            }

            total += weight

            var index = start
            var tintRed = weight
            var tintGreen = weight
            var tintBlue = weight

            for (step in path.faces) {
                val face = step.toInt()

                if (grid.closedToRays.isClosed(index, face)) {
                    val section = surfaces[VoxelGrid.sectionOf[index].toInt()]
                    val value = section.find(VoxelGrid.cellOf[index].toInt(), face)

                    if (value >= 0) {
                        red += section.value(value) * tintRed
                        green += section.value(value + 1) * tintGreen
                        blue += section.value(value + 2) * tintBlue
                    }

                    break
                }

                index += VoxelGrid.step[face]

                if (grid.closedToRays[index].toInt() and VoxelGrid.TINTED != 0) {
                    val color = grid.kindAt(index).tint
                    tintRed *= red(color)
                    tintGreen *= green(color)
                    tintBlue *= blue(color)
                }
            }
        }

        out[cell * 3] = red / total
        out[cell * 3 + 1] = green / total
        out[cell * 3 + 2] = blue / total
    }

    /** Surfaces see what is in front of them, straight ahead the most. In a corner that is worked out for all of them together. */
    private fun weight(path: Path, nearby: Int): Float {
        if (nearby == 0) {
            return 1f
        }

        var weight = 0f

        for (face in 0 until Face.COUNT) {
            if (nearby shr face and 1 != 0) {
                weight += max(0f, -(path.x * Face.x[face] + path.y * Face.y[face] + path.z * Face.z[face]))
            }
        }

        return weight
    }

    /** Hides the pattern of single rays. */
    private fun blend(out: FloatArray, isLit: BooleanArray): Boolean {
        blur(gathered, blurred, 1)
        blur(blurred, gathered, 2)

        var isAnyLit = false
        var target = 0

        for (y in 2 until GATHER_SIZE - 2) {
            for (z in 2 until GATHER_SIZE - 2) {
                for (x in 2 until GATHER_SIZE - 2) {
                    val cell = (y * GATHER_SIZE + z) * GATHER_SIZE + x

                    if (isGathered[cell]) {
                        isLit[target] = true

                        for (channel in 0..2) {
                            val value = gathered[cell * 3 + channel]
                            out[target * 3 + channel] = value
                            isAnyLit = isAnyLit || value > 0f
                        }
                    }

                    target++
                }
            }
        }

        return isAnyLit
    }

    private val blurred = FloatArray(GATHER_CELLS * 3)

    /** Only goes between blocks that are open to each other. */
    private fun blur(from: FloatArray, to: FloatArray, margin: Int) {
        for (y in margin until GATHER_SIZE - margin) {
            for (z in margin until GATHER_SIZE - margin) {
                for (x in margin until GATHER_SIZE - margin) {
                    val cell = (y * GATHER_SIZE + z) * GATHER_SIZE + x

                    if (!isGathered[cell]) {
                        continue
                    }

                    val index = VoxelGrid.index(FIRST + x, FIRST + y, FIRST + z)
                    var red = from[cell * 3]
                    var green = from[cell * 3 + 1]
                    var blue = from[cell * 3 + 2]
                    var weight = 1

                    for (face in 0 until Face.COUNT) {
                        val next = cell + (Face.y[face] * GATHER_SIZE + Face.z[face]) * GATHER_SIZE + Face.x[face]

                        if (isGathered[next] && !grid.closedToRays.isClosed(index, face)) {
                            red += from[next * 3]
                            green += from[next * 3 + 1]
                            blue += from[next * 3 + 2]
                            weight++
                        }
                    }

                    to[cell * 3] = red / weight
                    to[cell * 3 + 1] = green / weight
                    to[cell * 3 + 2] = blue / weight
                }
            }
        }
    }
}

/** Two more on each side than in the result, one for each time that it is blurred. */
private const val GATHER_SIZE = BounceLight.SIZE + 4
private const val FIRST = VoxelGrid.ORIGIN - 3
private const val GATHER_CELLS = GATHER_SIZE * GATHER_SIZE * GATHER_SIZE

/** A light at a place relative to the section that is being solved. */
class PlacedLight(@JvmField val kind: VoxelLight, @JvmField val x: Float, @JvmField val y: Float, @JvmField val z: Float) {
    fun reachesSection(): Boolean {
        val dx = x - x.coerceIn(0f, 16f)
        val dy = y - y.coerceIn(0f, 16f)
        val dz = z - z.coerceIn(0f, 16f)
        return dx * dx + dy * dy + dz * dz < kind.radius * kind.radius
    }
}

private fun red(color: Int) = (color shr 16 and 0xFF) / 255f
private fun green(color: Int) = (color shr 8 and 0xFF) / 255f
private fun blue(color: Int) = (color and 0xFF) / 255f
