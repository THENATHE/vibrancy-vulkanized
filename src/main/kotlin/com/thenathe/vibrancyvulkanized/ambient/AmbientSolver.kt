package com.thenathe.vibrancyvulkanized.ambient

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.core.SectionPos
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** What the solver has to know besides the blocks. */
data class AmbientOptions(
    val smooth: Boolean,
    val bounce: Boolean,
    val lightBrightness: Float,
    val glowBrightness: Float,
    val sun: VoxelSun?
)

/** Both are laid out like a tile of [AmbientAtlas], four bytes per block. Null if there is nothing new. */
class AmbientResult(val section: Long, val levels: ByteArray?, val bounce: ByteArray?)

/**
 * Keeps the blocks around the camera and works out what light does in them, one section at a time and nearest first. Knows
 * what has to be worked out again when something changes. Does not know about threads, see [AmbientWorker].
 */
class AmbientSolver(private val sectionsY: IntRange) {
    companion object {
        /** The brightest bounced light that can be stored. */
        const val MAX_BOUNCE = 0.3f

        private const val SUN_REACH = 4
    }

    private class Section(val key: Long, val blocks: VoxelSection) {
        var lamps = IntArray(0)
        /** Lit by lamps and the sun only. */
        var direct: LitSurfaces? = null
        /** With the light of other surfaces. */
        var surfaces: LitSurfaces? = null
        var isDirectDirty = true
        var areSurfacesDirty = true
        var areLevelsDirty = true
        var isBounceDirty = true
        /** On screen lately, which puts it before all that aren't. */
        var isWanted = false

        val x = SectionPos.x(key)
        val y = SectionPos.y(key)
        val z = SectionPos.z(key)
    }

    val kinds = VoxelKinds()
    private val grid = VoxelGrid(kinds)
    private val roundLight = RoundLight(grid)
    private val bounceLight = BounceLight(grid)

    private val sections = Long2ObjectOpenHashMap<Section>()
    private var options = AmbientOptions(false, false, 1f, 1f, null)
    private var centerX = 0
    private var centerY = 0
    private var centerZ = 0
    private var loaded = Long.MIN_VALUE

    private val blockLevels = ByteArray(RoundLight.CELLS)
    private val skyLevels = ByteArray(RoundLight.CELLS)
    private val bounce = FloatArray(BounceLight.CELLS * 3)
    private val isLit = BooleanArray(BounceLight.CELLS)

    fun setCenter(center: Long) {
        centerX = SectionPos.x(center)
        centerY = SectionPos.y(center)
        centerZ = SectionPos.z(center)
    }

    fun setOptions(options: AmbientOptions) {
        val old = this.options
        this.options = options

        for (section in sections.values) {
            section.areLevelsDirty = section.areLevelsDirty || (options.smooth && !old.smooth)

            if (options.bounce && !old.bounce) {
                section.isBounceDirty = true
                section.areSurfacesDirty = true
                section.isDirectDirty = true
            } else if (options.sun != old.sun || options.lightBrightness != old.lightBrightness || options.glowBrightness != old.glowBrightness) {
                section.isDirectDirty = true
            }
        }
    }

    fun setWanted(key: Long) {
        sections[key]?.isWanted = true
    }

    /** Works out the light of a section again although nothing has changed. */
    fun redo(key: Long) {
        sections[key]?.let {
            it.areLevelsDirty = true
            it.isBounceDirty = true
        }
    }

    fun put(key: Long, blocks: VoxelSection) {
        val old = sections[key]

        if (old != null && old.blocks.hasSameBlocks(blocks)) {
            if (!old.blocks.hasSameSky(blocks)) {
                replace(old, blocks)
                forEachAround(key) { it.areLevelsDirty = true }
                sections[key].isDirectDirty = true
            }

            return
        }

        replace(old ?: Section(key, blocks), blocks)
        forEachAround(key) {
            it.areLevelsDirty = true
            it.isDirectDirty = true
            it.areSurfacesDirty = true
            it.isBounceDirty = true
        }
        invalidateShade(key)
    }

    private fun replace(old: Section, blocks: VoxelSection) {
        val section = Section(old.key, blocks)
        section.lamps = blocks.find { kinds[it].light != null }
        section.direct = old.direct
        section.surfaces = old.surfaces
        section.isDirectDirty = old.isDirectDirty
        section.areSurfacesDirty = old.areSurfacesDirty
        section.areLevelsDirty = old.areLevelsDirty
        section.isWanted = old.isWanted
        section.isBounceDirty = old.isBounceDirty
        sections.put(old.key, section)
        loaded = Long.MIN_VALUE
    }

    fun remove(key: Long) {
        sections.remove(key)
        loaded = Long.MIN_VALUE
    }

    private inline fun forEachAround(key: Long, action: (Section) -> Unit) {
        for (y in -1..1) {
            for (z in -1..1) {
                for (x in -1..1) {
                    sections[SectionPos.offset(key, x, y, z)]?.let(action)
                }
            }
        }
    }

    /** Sections that the changed one could be keeping the sun from. */
    private fun invalidateShade(key: Long) {
        val sun = options.sun ?: return

        for (section in sections.values) {
            val dx = SectionPos.x(key) - section.x
            val dy = SectionPos.y(key) - section.y
            val dz = SectionPos.z(key) - section.z
            val along = dx * sun.x + dy * sun.y + dz * sun.z

            if (along > 0 && along <= SUN_REACH + 1) {
                val away = max(abs(dx - sun.x * along), max(abs(dy - sun.y * along), abs(dz - sun.z * along)))

                if (away <= 1.5f) {
                    section.isDirectDirty = true
                }
            }
        }
    }

    /** Does the most urgent piece of work. Returns null if that has nothing to show, [isIdle] says if there is more to do. */
    fun step(): AmbientResult? {
        val section = next()
        isIdle = section == null

        if (section == null) {
            return null
        }

        if (options.bounce) {
            updateSurfaces(section)
        }

        val needsLevels = options.smooth && section.areLevelsDirty
        val needsBounce = options.bounce && section.isBounceDirty

        if (section.blocks.isAllAir || !isReady(section) || (!needsLevels && !needsBounce)) {
            return null
        }

        val levels = if (needsLevels) solveLevels(section) else null
        val bounce = if (needsBounce) solveBounce(section) else null
        return AmbientResult(section.key, levels, bounce)
    }

    var isIdle = true
        private set

    private fun next(): Section? {
        var best: Section? = null
        var bestDistance = Int.MAX_VALUE

        for (section in sections.values) {
            val needsSurfaces = options.bounce && (section.isDirectDirty || section.areSurfacesDirty)
            // air has nothing in it that could be lit, but can have the floor of the section below in front of it
            val needsResult = !section.blocks.isAllAir &&
                ((options.smooth && section.areLevelsDirty) || (options.bounce && section.isBounceDirty))

            if (!needsSurfaces && !needsResult) {
                continue
            }

            val distance = max(abs(section.x - centerX), abs(section.z - centerZ)) + abs(section.y - centerY) + if (section.isWanted) 0 else 100

            if (distance < bestDistance && (needsSurfaces || isReady(section))) {
                best = section
                bestDistance = distance
            }
        }

        return best
    }

    /** Whether everything next to it is known, as far as there is anything. */
    private fun isReady(section: Section): Boolean {
        for (y in -1..1) {
            if (section.y + y !in sectionsY) {
                continue
            }

            for (z in -1..1) {
                for (x in -1..1) {
                    if (!sections.containsKey(SectionPos.asLong(section.x + x, section.y + y, section.z + z))) {
                        return false
                    }
                }
            }
        }

        return true
    }

    private fun load(section: Section) {
        if (loaded != section.key) {
            grid.load(Array(27) { sections[neighbor(section, it)]?.blocks })
            loaded = section.key
        }
    }

    private fun neighbor(section: Section, index: Int) = SectionPos.asLong(section.x + index % 3 - 1, section.y + index / 9 - 1, section.z + index / 3 % 3 - 1)

    private fun solveLevels(section: Section): ByteArray {
        load(section)
        roundLight.solveBlockLight(blockLevels)
        roundLight.solveSkyLight(skyLevels)
        section.areLevelsDirty = false

        return AmbientTile.write { tile ->
            AmbientTile.forEachBlock(RoundLight.SIZE) { cell, target, x, y, z ->
                if (!grid.closedToLight.isSolid(VoxelGrid.index(x, y, z))) {
                    tile[target] = blockLevels[cell]
                    tile[target + 1] = skyLevels[cell]
                    tile[target + 3] = -1
                }
            }
        }
    }

    private fun updateDirect(section: Section) {
        if (!section.isDirectDirty) {
            return
        }

        section.isDirectDirty = false

        if (section.blocks.isAllAir && neighborsAreAir(section)) {
            section.direct = LitSurfaces.DARK
            return
        }

        load(section)

        val lights = ArrayList<PlacedLight>()

        for (index in 0 until 27) {
            val neighbor = sections[neighbor(section, index)] ?: continue

            for (cell in neighbor.lamps) {
                val light = kinds[neighbor.blocks.kindAt(cell)].light!!
                lights.add(PlacedLight(
                    light.copy(
                        red = light.red * options.lightBrightness,
                        green = light.green * options.lightBrightness,
                        blue = light.blue * options.lightBrightness
                    ),
                    (neighbor.x - section.x) * 16 + (cell and 15) + light.offsetX,
                    (neighbor.y - section.y) * 16 + (cell shr 8) + light.offsetY,
                    (neighbor.z - section.z) * 16 + (cell shr 4 and 15) + light.offsetZ
                ))
            }
        }

        val direct = bounceLight.light(lights, options.sun, options.glowBrightness) { x, y, z ->
            val far = sections[SectionPos.asLong(section.x + (x shr 4), section.y + (y shr 4), section.z + (z shr 4))]
            if (far == null) 0 else kinds.closedToRays[far.blocks.kindAt(VoxelSection.index(x and 15, y and 15, z and 15)).code].toInt()
        }

        if (section.direct?.isSameAs(direct) != true) {
            section.direct = direct
            forEachAround(section.key) { it.areSurfacesDirty = true }
        }
    }

    private fun updateSurfaces(section: Section) {
        updateDirect(section)

        if (!section.areSurfacesDirty) {
            return
        }

        val direct = aroundIt(section, ::updateDirect) { it.direct }
        section.areSurfacesDirty = false
        load(section)
        val surfaces = bounceLight.bounce(direct)

        if (section.surfaces?.isSameAs(surfaces) != true) {
            section.surfaces = surfaces
            forEachAround(section.key) { it.isBounceDirty = true }
        }
    }

    /** What the 27 sections around one have, after bringing each of them up to date. Those that aren't known are dark. */
    private inline fun aroundIt(section: Section, update: (Section) -> Unit, get: (Section) -> LitSurfaces?) = Array(27) { index ->
        sections[neighbor(section, index)]?.let {
            update(it)
            get(it)
        } ?: LitSurfaces.DARK
    }

    private fun neighborsAreAir(section: Section): Boolean {
        var isAir = true
        forEachAround(section.key) { isAir = isAir && it.blocks.isAllAir }
        return isAir
    }

    private fun solveBounce(section: Section): ByteArray {
        val surfaces = aroundIt(section, ::updateSurfaces) { it.surfaces }
        load(section)
        bounceLight.gather(surfaces, bounce, isLit)
        section.isBounceDirty = false

        return AmbientTile.write { tile ->
            AmbientTile.forEachBlock(BounceLight.SIZE) { cell, target, _, _, _ ->
                if (isLit[cell]) {
                    tile[target] = encode(bounce[cell * 3])
                    tile[target + 1] = encode(bounce[cell * 3 + 1])
                    tile[target + 2] = encode(bounce[cell * 3 + 2])
                    tile[target + 3] = -1
                }
            }
        }
    }

    private fun encode(value: Float) = (value / MAX_BOUNCE * 255).roundToInt().coerceAtMost(255).toByte()

    val sectionCount: Int
        get() = sections.size
}

/**
 * How the blocks of a section and [MARGIN] more on every side are laid out in a flat texture: five layers to a row. One block
 * around is what filtering needs, and the second one is for looking at how light changes in front of a surface.
 */
object AmbientTile {
    const val MARGIN = 2
    const val SIZE = 16 + 2 * MARGIN
    const val LAYERS_PER_ROW = 5
    const val WIDTH = SIZE * LAYERS_PER_ROW
    const val HEIGHT = SIZE * (SIZE / LAYERS_PER_ROW)
    const val BYTES = WIDTH * HEIGHT * 4

    /** Of the first byte. Coordinates start at 0 where the margin does. Layers go along z. */
    fun index(x: Int, y: Int, z: Int) = ((z / LAYERS_PER_ROW * SIZE + y) * WIDTH + z % LAYERS_PER_ROW * SIZE + x) * 4

    inline fun write(fill: (ByteArray) -> Unit) = ByteArray(BYTES).also(fill)

    /**
     * Goes through a cube of [size] blocks around the middle of the section. Passes the number of the block, where its bytes
     * are, and its place in a [VoxelGrid].
     */
    inline fun forEachBlock(size: Int, action: (Int, Int, Int, Int, Int) -> Unit) {
        val margin = (size - 16) / 2
        val offset = MARGIN - margin
        val first = VoxelGrid.ORIGIN - margin
        var cell = 0

        for (y in 0 until size) {
            for (z in 0 until size) {
                for (x in 0 until size) {
                    action(cell++, index(x + offset, y + offset, z + offset), first + x, first + y, first + z)
                }
            }
        }
    }
}
