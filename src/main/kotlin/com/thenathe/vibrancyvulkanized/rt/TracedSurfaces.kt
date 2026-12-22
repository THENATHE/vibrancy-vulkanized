package com.thenathe.vibrancyvulkanized.rt

import com.thenathe.vibrancyvulkanized.ambient.VoxelSun
import it.unimi.dsi.fastutil.ints.IntArrayList
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.world.level.levelgen.structure.BoundingBox
import org.lwjgl.system.MemoryUtil
import org.lwjgl.vulkan.VkCommandBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** What global illumination is made from, apart from the blocks. */
internal data class LightSources(val sun: VoxelSun?, val lampBrightness: Float, val glowBrightness: Float)

/**
 * Keeps the light that bounces onto every surface around the camera, see [SectionSurfaces]. Each surface has a page of
 * [SurfaceTracer.PAGE_SIZE] x [SurfaceTracer.PAGE_SIZE] texels, which rays fill in once and which then stays as it is until
 * something near it changes. This class knows what has to be worked out and in which order, [SurfaceTracer] does it.
 *
 * Sections go through the stages from [LIGHT] to [DONE]. Each one only needs what sections next to it did in the stages
 * before, and waits for that. So the result is the same whatever comes first, and there are no seams between sections.
 *
 * [RayPace] limits the time that rays take in a frame. A larger scene or more changes take longer, but never cost more per
 * frame.
 */
internal class TracedSurfaces(private val memory: DeviceMemory) : AutoCloseable {
    companion object {
        /** Sections around the camera's own whose surfaces are lit. One more is in the structure, for rays to end in. */
        const val RADIUS = 4
        const val RADIUS_Y = 2

        /** Sections along x and z, and along y, before places in the table repeat. The same as in ambient_volume.glsl. */
        private const val TABLE_WIDTH = 16
        private const val TABLE_HEIGHT = 12
        private const val TABLE_ENTRY_BYTES = 16
        private const val TABLE_BYTES = TABLE_WIDTH * TABLE_WIDTH * TABLE_HEIGHT * TABLE_ENTRY_BYTES
        /** A number of blocks after which places repeat along every axis. */
        const val TABLE_PERIOD = TABLE_WIDTH * TABLE_HEIGHT / 4 * 16

        /** Surfaces of new blocks that are done at once, no matter how many rays there are left. */
        private const val MAX_FRESH_PER_FRAME = 192
        private const val SKY_CHECKS_PER_FRAME = 8

        /** Times that light is passed on between surfaces before what gets to each texel is worked out. */
        const val BOUNCES = 2
        /** Times that rays are sent from every texel, each time in other directions. */
        const val ROUNDS = 12

        /** How brightly lamps and the sun shine on surfaces. */
        const val LIGHT = 0
        /** The first of [BOUNCES]. */
        const val BOUNCE = LIGHT + 1
        /** The first of [ROUNDS]. After it there is something to show. */
        const val GATHER = BOUNCE + BOUNCES
        const val FILTER = GATHER + ROUNDS
        const val DONE = FILTER + 1

        /** While light changes slowly, the first new result is mixed with the old one. */
        private const val FADE_WEIGHT = 0.5f
        /** The sun has to turn by less than this, and change its colour by less than that part, for it to be slow. */
        private const val SLOW_SUN_COSINE = 0.94f
        private const val SLOW_SUN_CHANGE = 0.25f

        private const val FADE_IN_SECONDS = 0.3f
        /** Changes that follow each other this quickly are one, such as those of a door or an explosion. */
        private const val BURST_NANOSECONDS = 200_000_000L
        /** Blocks from the camera up to which a change has to show at once. */
        private const val URGENT_DISTANCE = 24.0
        private const val MAX_LAMPS = 64
        /** How far away, in blocks, something can still shade a section from the sun. */
        private const val SUN_REACH = 72

        fun tableIndex(x: Int, y: Int, z: Int) =
            (Math.floorMod(y, TABLE_HEIGHT) * TABLE_WIDTH + Math.floorMod(z, TABLE_WIDTH)) * TABLE_WIDTH + Math.floorMod(x, TABLE_WIDTH)

        /** What sections next to one have to be done with before it can go through [stage]. */
        fun requiredStage(stage: Int) = when {
            stage <= GATHER -> stage
            stage < FILTER -> GATHER
            else -> stage
        }

        fun isSlowChange(old: VoxelSun?, new: VoxelSun?): Boolean {
            if (old == null || new == null) {
                return false
            }

            val cosine = old.x * new.x + old.y * new.y + old.z * new.z
            val change = max(abs(old.red - new.red), max(abs(old.green - new.green), abs(old.blue - new.blue)))
            return cosine >= SLOW_SUN_COSINE && change <= max(old.red, max(old.green, old.blue)) * SLOW_SUN_CHANGE
        }
    }

    private class Section(val key: Long) {
        val pos: SectionPos = SectionPos.of(key)
        var data: SectionSurfaces = SectionSurfaces.EMPTY
        var buffer: DeviceMemory.Buffer? = null

        var stage = LIGHT
        /** The next surface in this stage. */
        var next = 0
        var isFading = false

        var isShown = false
        var strength = 0f
        /** Whether everything is there that rays from this section could hit. Without it light would shine through walls. */
        var isReady = false
        /** Only sections close enough to be lit have pages. */
        var hasPages = false
        var isUploadDue = false
        /** Whether some sections next to it were too far away to be lit when this one was. */
        var isAtBorder = false
        var isSkyDue = false
        /** Where the last change was that this section has to follow, for the order of work. */
        var change: BoundingBox? = null
        /** When it last had a result and had to start over. */
        var restartTime = 0L

        val isDone: Boolean
            get() = stage == DONE

        val hasResult: Boolean
            get() = stage > GATHER
    }

    /** Changes of blocks in a section that the light doesn't follow yet. */
    private class Change(val blocks: BoundingBox, val haveLampsChanged: Boolean)

    private val sections = Long2ObjectOpenHashMap<Section>()
    private val freePages = IntArrayList(IntArray(SurfaceTracer.PAGES) { SurfaceTracer.PAGES - 1 - it })
    private val fresh = ArrayList<Pair<Section, Int>>()
    private val changes = Long2ObjectOpenHashMap<Change>()
    private var sources: LightSources? = null

    private val table = memory.deviceLocal(TABLE_BYTES.toLong(), DeviceMemory.STORAGE or DeviceCopies.TARGET)
    private var isTableDirty = true
    private var lastBuildVersion = -1L
    private var lastCamera: SectionPos? = null
    private var lastFrame = System.nanoTime()

    val tableAddress: Long
        get() = table.address

    /** Numbers for the debug screen. */
    var raysLastFrame = 0
        private set
    private var raysTraced = 0L

    fun address(key: Long): Long = sections[key]?.buffer?.address ?: 0L

    /** Takes over what a section looks like now. [changes] are the blocks that changed, null if it is only new here. */
    fun replace(commands: VkCommandBuffer, key: Long, data: SectionSurfaces, changes: BoundingBox?) {
        if (data.isEmpty && data.lamps.isEmpty()) {
            clear(key, changes)
            return
        }

        val section = sections.computeIfAbsent(key) { Section(it) }
        val old = section.data

        if (section.buffer != null && old.looksLike(data)) {
            // the terrain itself may have changed all the same, such as a torch that shades something
            section.isSkyDue = true
            changes?.let { addChange(key, it, false) }
            return
        }

        if (section.hasPages) {
            passOnPages(section, data)
        }

        section.data = data
        section.buffer?.release()
        section.buffer = memory.deviceLocal(data.bytes(), DeviceMemory.STORAGE or DeviceCopies.TARGET)
        upload(commands, section)
        isTableDirty = true

        if (changes != null && section.isShown) {
            section.next = 0
            addChange(key, changes, old.lamps != data.lamps)
        } else {
            restart(section, LIGHT, changes, false)
            changes?.let { addChange(key, it, old.lamps != data.lamps) }
        }
    }

    /** The section has nothing in it that light could fall on. */
    fun clear(key: Long, changes: BoundingBox?) {
        val hadLamps = sections[key]?.data?.lamps?.isNotEmpty() == true
        remove(key)
        changes?.let { addChange(key, it, hadLamps) }
    }

    fun remove(key: Long) {
        val section = sections.remove(key) ?: return
        takePages(section)
        section.buffer?.release()
        section.buffer = null
        isTableDirty = true
    }

    /** Surfaces that are still there keep their light until there is something better. Both lists are sorted. */
    private fun passOnPages(section: Section, new: SectionSurfaces) {
        val old = section.data.surfaces
        var next = 0

        fresh.removeIf { it.first === section }

        new.surfaces.forEachIndexed { index, surface ->
            while (next < old.size && old[next].key() < surface.key()) {
                freePage(old[next++])
            }

            if (next < old.size && old[next].key() == surface.key()) {
                surface.page = old[next++].page
            } else if (!freePages.isEmpty) {
                surface.page = freePages.popInt()
                fresh.add(section to index)
            }
        }

        while (next < old.size) {
            freePage(old[next++])
        }
    }

    private fun givePages(section: Section) {
        section.hasPages = true
        section.isUploadDue = true
        section.data.surfaces.forEach { if (!freePages.isEmpty) it.page = freePages.popInt() }
        restart(section, LIGHT, null, false)
    }

    private fun takePages(section: Section) {
        fresh.removeIf { it.first === section }
        section.data.surfaces.forEach(::freePage)
        section.hasPages = false
        section.isUploadDue = true
        section.isShown = false
        section.strength = 0f
        section.stage = LIGHT
        isTableDirty = true
    }

    private fun freePage(surface: SectionSurfaces.Surface) {
        if (surface.page != SectionSurfaces.NO_PAGE) {
            freePages.add(surface.page)
            surface.page = SectionSurfaces.NO_PAGE
        }
    }

    private fun upload(commands: VkCommandBuffer, section: Section) {
        val target = section.buffer ?: return
        DeviceCopies.write(commands, memory, target, section.data::write)
    }

    /** Goes back to [stage], or further if it wasn't there yet. */
    private fun restart(section: Section, stage: Int, change: BoundingBox?, isFading: Boolean) {
        // a slow change doesn't soften one that has to show at once and hasn't yet
        section.isFading = isFading && section.isShown && (section.isFading || section.hasResult)

        if (section.hasResult) {
            section.restartTime = System.nanoTime()
        }

        section.stage = min(section.stage, stage)
        section.next = 0
        section.isAtBorder = false
        section.change = change ?: section.change
    }

    /** Works out everything again that these sections and those next to them have to do with. */
    private fun relight(relit: Collection<Section>, change: BoundingBox?, isFading: Boolean) {
        relit.forEach { restart(it, LIGHT, change, isFading) }

        if (relit.isNotEmpty()) {
            sections.values
                .filter { it.stage > BOUNCE && relit.any { other -> distance(it.pos, other.pos) <= 1 } }
                .forEach { restart(it, BOUNCE, change, isFading) }
        }
    }

    private fun addChange(key: Long, blocks: BoundingBox, haveLampsChanged: Boolean) {
        val earlier = changes[key]
        changes[key] = Change(
            if (earlier == null) blocks else BoundingBox.encapsulating(earlier.blocks, blocks),
            haveLampsChanged || earlier?.haveLampsChanged == true
        )
    }

    /**
     * Lets the light follow changes. Where it is still busy with the last ones they wait for its first result, or flowing
     * lava would have it start over and over without ever getting anywhere.
     */
    private fun followChanges() {
        if (changes.isEmpty()) {
            return
        }

        val now = System.nanoTime()
        val busy = sections.values.filter { it.isReady && !it.hasResult && now - it.restartTime > BURST_NANOSECONDS }
        val next = changes.keys.filter { key -> busy.none { distance(it.pos, SectionPos.of(key)) <= 2 } }

        for (key in next) {
            val change = changes.remove(key)
            invalidate(SectionPos.of(key), change.blocks, change.haveLampsChanged)
        }
    }

    /** Starts over everywhere that the blocks in [changes] could make a difference. */
    private fun invalidate(changed: SectionPos, changes: BoundingBox, haveLampsChanged: Boolean) {
        val near = sections.values.filter { distance(it.pos, changed) <= 1 }

        if (haveLampsChanged) {
            relight(near, changes, false)
        } else {
            // what this does to light that has bounced on from there is too little to be seen
            near.forEach { restart(it, LIGHT, changes, false) }
        }

        relight(sections.values.filter { distance(it.pos, changed) > 1 && it.data.hasSky && isInSunPath(it.pos, changed) }, changes, false)
    }

    private fun distance(a: SectionPos, b: SectionPos) = max(abs(a.x - b.x), max(abs(a.y - b.y), abs(a.z - b.z)))

    /** Whether [blocker] lies between [section] and the sun, or close to that line. */
    private fun isInSunPath(section: SectionPos, blocker: SectionPos): Boolean {
        val sun = sources?.sun ?: return false
        val x = (blocker.x - section.x) * 16f
        val y = (blocker.y - section.y) * 16f
        val z = (blocker.z - section.z) * 16f
        val along = x * sun.x + y * sun.y + z * sun.z

        return along > 0 && along <= SUN_REACH &&
            max(abs(x - sun.x * along), max(abs(y - sun.y * along), abs(z - sun.z * along))) <= 24f
    }

    private fun lampsReaching(section: Section): List<TracedLamp> {
        val found = ArrayList<TracedLamp>()

        for (index in 0 until 27) {
            val neighbor = sections[SectionPos.offset(section.key, index % 3 - 1, index / 9 - 1, index / 3 % 3 - 1)] ?: continue

            for (lamp in neighbor.data.lamps) {
                val x = neighbor.pos.minBlockX() + lamp.x()
                val y = neighbor.pos.minBlockY() + lamp.y()
                val z = neighbor.pos.minBlockZ() + lamp.z()
                val dx = x - x.coerceIn(section.pos.minBlockX().toFloat(), section.pos.minBlockX() + 16f)
                val dy = y - y.coerceIn(section.pos.minBlockY().toFloat(), section.pos.minBlockY() + 16f)
                val dz = z - z.coerceIn(section.pos.minBlockZ().toFloat(), section.pos.minBlockZ() + 16f)
                val distance = dx * dx + dy * dy + dz * dz

                if (distance < lamp.radius() * lamp.radius()) {
                    found.add(TracedLamp(neighbor.pos, lamp, distance))
                }
            }
        }

        return if (found.size <= MAX_LAMPS) found else found.sortedBy { it.distance }.take(MAX_LAMPS)
    }

    /** Light levels of a section changed, which can mean that the sky does or doesn't reach it any more. */
    fun lightChanged(key: Long) {
        sections[key]?.isSkyDue = true
    }

    /** Whether [record] has something to do. */
    fun needsRecording(): Boolean {
        val now = System.nanoTime()
        val step = min((now - lastFrame) / 1e9f, 0.1f)
        frameSeconds = step
        lastFrame = now

        for (section in sections.values) {
            if (section.isShown && section.strength < 1f) {
                section.strength = min(section.strength + step / FADE_IN_SECONDS, 1f)
                isTableDirty = true
            }
        }

        return isTableDirty || sections.values.any { it.isSkyDue || it.isUploadDue }
    }

    private var frameSeconds = 0f

    /** Brings the tables that shaders look things up in up to date. */
    fun record(commands: VkCommandBuffer, level: ClientLevel) {
        sections.values.filter { it.isSkyDue }.take(SKY_CHECKS_PER_FRAME).forEach { section ->
            section.isSkyDue = false

            if (SurfaceCollector.readSky(level, section.pos.origin(), section.data)) {
                section.isUploadDue = true
                relight(listOf(section), null, false)
            }
        }

        for (section in sections.values) {
            if (section.isUploadDue) {
                section.isUploadDue = false
                upload(commands, section)
            }
        }

        if (isTableDirty) {
            isTableDirty = false
            DeviceCopies.write(commands, memory, table) { target ->
                MemoryUtil.memSet(target, 0, TABLE_BYTES.toLong())

                for (section in sections.values) {
                    // some are kept for a while after the camera has left, and could have the same place as others
                    if (lastCamera?.let { isInRange(section.pos, it, 1) } != true) {
                        continue
                    }

                    val entry = target + tableIndex(section.pos.x, section.pos.y, section.pos.z).toLong() * TABLE_ENTRY_BYTES
                    MemoryUtil.memPutLong(entry, section.buffer?.address ?: 0L)
                    MemoryUtil.memPutFloat(entry + 8, section.strength)
                }
            }
        }
    }

    /** Hands out the work of this frame. [isVisible] tells which sections were on screen lately. */
    fun schedule(terrain: TracedTerrain, camera: BlockPos, sources: LightSources, isVisible: (Long) -> Boolean, tracer: SurfaceTracer) {
        follow(sources)
        followChanges()

        val cameraSection = SectionPos.of(camera)
        updateReadiness(terrain, cameraSection)
        var rays = scheduleFresh(tracer)
        val waiting = sections.values.filter { it.isReady && !it.isDone }.toMutableList()
        val effort = when {
            waiting.any { section -> section.change?.let { distance(it, camera) <= URGENT_DISTANCE } == true } -> RayPace.Effort.URGENT
            waiting.all { it.isFading } -> RayPace.Effort.CALM
            else -> RayPace.Effort.NORMAL
        }
        val budget = tracer.pace.rays(frameSeconds, effort)
        var hasAdvanced = true

        // one stage after the other as long as there are rays left. The tracer draws them in that order, too
        while (rays < budget && hasAdvanced && waiting.isNotEmpty()) {
            hasAdvanced = false
            waiting.sortBy { urgency(it, camera, isVisible) }

            for (section in waiting) {
                if (rays >= budget) {
                    break
                }

                if (canAdvance(section)) {
                    rays += advance(section, budget - rays, tracer)
                    hasAdvanced = true
                }
            }

            waiting.removeIf { it.isDone }
        }

        raysLastFrame = rays
    }

    private fun follow(sources: LightSources) {
        val old = this.sources

        if (old == null || old == sources) {
            this.sources = sources
            return
        }

        val isOnlySun = old.copy(sun = sources.sun) == sources
        val isSlow = isOnlySun && isSlowChange(old.sun, sources.sun)

        // a slow graphics card would never get to the end if every step of the sun made it start over
        if (isSlow && sections.values.any { it.isReady && !it.isDone }) {
            return
        }

        this.sources = sources
        relight(sections.values.filter { !isOnlySun || it.data.hasSky }, null, isSlow)
    }

    private fun isInRange(pos: SectionPos, camera: SectionPos, margin: Int = 0) =
        abs(pos.x - camera.x) <= RADIUS + margin && abs(pos.y - camera.y) <= RADIUS_Y + margin && abs(pos.z - camera.z) <= RADIUS + margin

    private fun updateReadiness(terrain: TracedTerrain, camera: SectionPos) {
        if (terrain.buildVersion != lastBuildVersion || camera != lastCamera) {
            lastBuildVersion = terrain.buildVersion
            lastCamera = camera
            isTableDirty = true
            sections.values.forEach { it.isReady = isInRange(it.pos, camera) && areSurroundingsBuilt(terrain, it.pos) }

            sections.values.filter { it.hasPages && !isInRange(it.pos, camera, 1) }.forEach(::takePages)
            sections.values.filter { it.isReady && !it.hasPages }.sortedBy { distance(it.pos, camera) }.forEach(::givePages)

            // those that were at the border and aren't any more
            sections.values.filter { it.isAtBorder && it.isReady && !hasBorder(it) }.forEach { restart(it, BOUNCE, null, true) }
        }
    }

    private fun neighbors(section: Section) = (0 until 27).asSequence()
        .mapNotNull { sections[SectionPos.offset(section.key, it % 3 - 1, it / 9 - 1, it / 3 % 3 - 1)] }

    private fun hasBorder(section: Section) = neighbors(section).any { !it.isReady }

    private fun areSurroundingsBuilt(terrain: TracedTerrain, pos: SectionPos): Boolean {
        for (y in -1..1) {
            for (z in -1..1) {
                for (x in -1..1) {
                    if (!terrain.isBuilt(pos.x + x, pos.y + y, pos.z + z)) {
                        return false
                    }
                }
            }
        }

        return true
    }

    private fun canAdvance(section: Section): Boolean {
        val required = requiredStage(section.stage)
        return !section.isUploadDue && neighbors(section).all { it.stage >= required || !it.isReady }
    }

    /** What changed comes first, then what is on screen, each from near to far. */
    private fun urgency(section: Section, camera: BlockPos, isVisible: (Long) -> Boolean): Double {
        val change = section.change
        // a first result everywhere is worth more than the best one nearby
        val later = max(section.stage - GATHER, 0) * 48.0

        if (change != null) {
            return distance(section.pos, change.center) + later - 400
        }

        return distance(section.pos, camera) + later + if (isVisible(section.key)) 0.0 else 200.0
    }

    private fun distance(section: SectionPos, pos: BlockPos): Double {
        return distance(BoundingBox(section.minBlockX(), section.minBlockY(), section.minBlockZ(), section.maxBlockX(), section.maxBlockY(), section.maxBlockZ()), pos)
    }

    private fun distance(blocks: BoundingBox, pos: BlockPos): Double {
        val x = pos.x - pos.x.coerceIn(blocks.minX(), blocks.maxX())
        val y = pos.y - pos.y.coerceIn(blocks.minY(), blocks.maxY())
        val z = pos.z - pos.z.coerceIn(blocks.minZ(), blocks.maxZ())
        return kotlin.math.sqrt((x * x + y * y + z * z).toDouble())
    }

    /**
     * Pages still have the light of another surface in them that used them before. Those that can already be seen get their
     * own in the same frame, all others are emptied, which makes the shader leave them out.
     */
    private fun scheduleFresh(tracer: SurfaceTracer): Int {
        var rays = 0
        var done = 0

        var lampsOf: Section? = null
        var lamps = SurfaceTracer.NO_LAMPS

        for ((section, index) in fresh) {
            if (section.isShown && section.isReady && done < MAX_FRESH_PER_FRAME) {
                if (lampsOf !== section) {
                    lampsOf = section
                    lamps = tracer.lamps(lampsReaching(section), sources!!)
                }

                val surface = section.data.surfaces[index]
                rays += tracer.light(section.pos, surface, index, section.buffer!!.address, lamps)
                repeat(BOUNCES) { rays += tracer.bounce(section.pos, surface, it) }
                rays += tracer.gather(section.pos, surface, 0)
                tracer.filter(section.pos, surface, 1f)
                done++
            } else if (section.isShown) {
                tracer.empty(section.pos, section.data.surfaces[index])
            }
        }

        fresh.clear()
        return rays
    }

    /** Does the work of the stage for one surface after the other, until there are none or no rays left. */
    private fun advance(section: Section, budget: Int, tracer: SurfaceTracer): Int {
        val surfaces = section.data.surfaces
        val stage = section.stage
        val lamps = if (stage == LIGHT) tracer.lamps(lampsReaching(section), sources!!) else SurfaceTracer.NO_LAMPS
        var rays = 0

        if (stage == BOUNCE) {
            section.isAtBorder = hasBorder(section)
        }

        while (section.next < surfaces.size && rays < budget) {
            val index = section.next++
            val surface = surfaces[index]

            when {
                stage == LIGHT -> rays += tracer.light(section.pos, surface, index, section.buffer!!.address, lamps)
                stage < GATHER -> rays += tracer.bounce(section.pos, surface, stage - BOUNCE)
                stage < FILTER -> rays += tracer.gather(section.pos, surface, stage - GATHER)
                else -> tracer.filter(section.pos, surface, 1f)
            }
        }

        if (section.next >= surfaces.size) {
            section.next = 0
            section.stage++

            if (stage == GATHER) {
                surfaces.forEach { tracer.filter(section.pos, it, if (section.isFading) FADE_WEIGHT else 1f) }
                section.isShown = true
            }

            if (section.isDone) {
                section.change = null
                section.isFading = false
            }
        }

        raysTraced += rays
        return rays
    }

    val isSettled: Boolean
        get() = fresh.isEmpty() && changes.isEmpty() && sections.values.none { it.isReady && (!it.isDone || it.isSkyDue || it.strength < 1f) }

    fun describe() = "surfaces=${SurfaceTracer.PAGES - freePages.size}/${SurfaceTracer.PAGES} sections=${sections.values.count { it.isShown }}/${sections.size} unfinished=${sections.values.count { it.isReady && !it.isDone }} " +
        "rays=$raysLastFrame traced=${raysTraced / 1_000_000}M tables=${sections.values.sumOf { it.buffer?.size ?: 0L } / 1024} KB"

    override fun close() {
        sections.values.forEach { it.buffer?.release() }
        sections.clear()
        table.release()
    }
}
