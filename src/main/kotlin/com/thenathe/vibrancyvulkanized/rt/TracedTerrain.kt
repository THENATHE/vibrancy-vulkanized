package com.thenathe.vibrancyvulkanized.rt

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.chunk.RenderRegionCache
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.world.level.levelgen.structure.BoundingBox
import net.typho.vibrancy.storage.RaytracedLight
import org.lwjgl.vulkan.VkCommandBuffer
import java.util.IdentityHashMap
import java.util.concurrent.TimeUnit

/**
 * The terrain that lights can reach, in one level. A section is meshed when the first light reaches it and again when its
 * blocks change, and dropped some time after the last light has gone. With [surfaces] the terrain around the camera is
 * there too, for global illumination.
 */
internal class TracedTerrain(
    client: Minecraft,
    private val level: ClientLevel,
    private val structures: AccelerationStructures,
    private val surfaces: TracedSurfaces?
) : AutoCloseable {
    companion object {
        /** About 128 KB each, so this is up to 128 MB. Lights that don't fit keep their shadow maps. */
        const val MAX_SECTIONS = 1024

        /** Meshes the worker is given at once, so that new changes don't wait behind a long queue. */
        private const val MAX_WAITING = 8
        private const val MAX_BUILDS_PER_FRAME = 8
        private val KEEP_UNUSED = TimeUnit.SECONDS.toNanos(10)
        private val KEEP_SCRATCH = TimeUnit.SECONDS.toNanos(5)
    }

    /** What meshes are made with. All of it is replaced on resource reload, and the texture coordinates in a mesh with it. */
    private data class MeshInputs(
        val level: ClientLevel?,
        val blockModels: Any,
        val fluidModels: Any,
        val blockColors: Any,
        val cutoutLeaves: Boolean
    ) {
        constructor(client: Minecraft) : this(
            client.level,
            client.modelManager.blockStateModelSet,
            client.modelManager.fluidStateModelSet,
            client.blockColors,
            client.options.cutoutLeaves().get()
        )
    }

    private class Entry(val key: Long) {
        val origin: BlockPos = SectionPos.of(key).origin()
        /** Null without blocks, and before the first mesh. */
        var section: AccelerationStructures.Section? = null
        /** Null as well if they are in [section]. */
        var plants: AccelerationStructures.Section? = null
        /** Whether the structure shows this section, if maybe not its latest changes. */
        var isBuilt = false
        var isDirty = true
        var isWaiting = false
        var isWanted = false
        var version = 0L
        var lastWanted = 0L
        /** What has changed since the last mesh was asked for, in blocks. */
        var changes: BoundingBox? = null
        var meshedChanges: BoundingBox? = null

        val structures
            get() = listOfNotNull(section, plants)

        fun release() {
            structures.forEach { it.release() }
            section = null
            plants = null
            isBuilt = false
            isDirty = true
        }
    }

    private class TracedLight(val sections: LongArray) {
        var isReady = false
    }

    private val inputs = MeshInputs(client)
    private val mesher = SectionMesher(client, surfaces != null)
    private val entries = Long2ObjectOpenHashMap<Entry>()
    private val sectionsY = level.minSectionY..level.maxSectionY

    /** Also has the lights that didn't fit, so that their sections aren't worked out again every time. */
    private var tracedLights = IdentityHashMap<RaytracedLight, TracedLight>()
    private var lights = listOf<RaytracedLight>()
    private var chosen = 0
    private var center: SectionPos? = null

    private var waiting = 0
    private var lastVersion = 0L
    private var sceneChanged = true
    private var hasSkipped = false
    private var sectionLimit = MAX_SECTIONS
    /** Changes whenever [isBuilt] does. */
    var buildVersion = 0L
        private set
    private var now = System.nanoTime()
    private var lastBuild = now
    private var sceneBuilds = 0

    /** Whether it belongs to another level, or to resources that have been replaced. */
    fun isOutdated(client: Minecraft) = inputs != MeshInputs(client)

    /** The lights that get a place in the structure, nearest first. */
    val chosenLights: List<RaytracedLight>
        get() = lights.subList(0, chosen)

    fun isReady(light: RaytracedLight) = tracedLights[light]?.isReady == true

    /** [nearest] is sorted by distance to [camera]. Returns whether anything is different from the last time. */
    fun select(nearest: List<RaytracedLight>, camera: SectionPos): Boolean {
        val center = camera.takeIf { surfaces != null }

        if (center == this.center && nearest.size == lights.size && nearest.indices.all { nearest[it] === lights[it] }) {
            return false
        }

        val traced = IdentityHashMap<RaytracedLight, TracedLight>()
        nearest.forEach {
            traced[it] = tracedLights[it] ?: TracedLight(SectionSelection.reached(it.x, it.y, it.z, it.info.radius.toDouble(), sectionsY.first, sectionsY.last))
        }

        val around = center?.let { SectionSelection.around(it, TracedSurfaces.RADIUS + 1, TracedSurfaces.RADIUS_Y + 1, sectionsY.first, sectionsY.last) } ?: LongArray(0)
        val selection = SectionSelection.choose(nearest.map { traced.getValue(it).sections }, MAX_SECTIONS, around)
        this.center = center
        sectionLimit = MAX_SECTIONS + around.size
        tracedLights = traced
        lights = nearest
        chosen = selection.lights

        selection.sections.forEach { key -> entries.computeIfAbsent(key) { Entry(it) } }

        for (entry in entries.values) {
            val isWanted = selection.sections.contains(entry.key)

            if (entry.isWanted != isWanted) {
                entry.isWanted = isWanted
                entry.lastWanted = now
                sceneChanged = sceneChanged || entry.structures.isNotEmpty()
            }
        }

        return true
    }

    fun blockChanged(pos: BlockPos) {
        // a block's faces depend on its neighbours, so one at the edge changes the next section too
        for (x in ((pos.x - 1) shr 4)..((pos.x + 1) shr 4)) {
            for (y in ((pos.y - 1) shr 4)..((pos.y + 1) shr 4)) {
                for (z in ((pos.z - 1) shr 4)..((pos.z + 1) shr 4)) {
                    val entry = entries[SectionPos.asLong(x, y, z)] ?: continue
                    entry.isDirty = true

                    if (surfaces != null) {
                        @Suppress("DEPRECATION")
                        entry.changes = entry.changes?.encapsulate(pos) ?: BoundingBox(pos)
                    }
                }
            }
        }
    }

    fun chunkLoaded(chunkX: Int, chunkZ: Int) {
        for (entry in entries.values) {
            if (SectionPos.x(entry.key) in chunkX - 1..chunkX + 1 && SectionPos.z(entry.key) in chunkZ - 1..chunkZ + 1) {
                entry.isDirty = true
            }
        }
    }

    /** Everything is placed relative to another point from now on. */
    fun originChanged() {
        sceneChanged = true
    }

    /** Asks for the meshes that are missing. Returns whether [record] has something to do. */
    fun update(): Boolean {
        now = System.nanoTime()
        dropUnused()
        requestMeshes()

        if (now - lastBuild > KEEP_SCRATCH) {
            structures.releaseScratch()
        }

        return sceneChanged || waiting > 0 || hasSkipped || structures.hasCompactionWaiting()
    }

    private fun dropUnused() {
        val isFull = entries.size > sectionLimit

        entries.values.removeIf { entry ->
            when {
                !level.chunkSource.hasChunk(SectionPos.x(entry.key), SectionPos.z(entry.key)) -> {
                    sceneChanged = sceneChanged || (entry.isWanted && entry.structures.isNotEmpty())
                    release(entry)
                    !entry.isWanted
                }
                !entry.isWanted && (isFull || now - entry.lastWanted > KEEP_UNUSED) -> {
                    release(entry)
                    true
                }
                else -> false
            }
        }
    }

    private fun release(entry: Entry) {
        if (entry.isBuilt) {
            buildVersion++
        }

        entry.release()
        surfaces?.remove(entry.key)
    }

    private fun requestMeshes() {
        if (waiting >= MAX_WAITING) {
            return
        }

        val due = entries.values.filter { it.isWanted && it.isDirty && !it.isWaiting && hasNeighbours(it.key) }

        if (due.isEmpty()) {
            return
        }

        // changes to what already casts shadows first, then the surroundings of the nearest light
        val center = center?.center() ?: lights.firstOrNull()?.pos ?: BlockPos.ZERO
        val regions = RenderRegionCache()

        for (entry in due.filterNot(::skipAir).sortedWith(compareBy({ !it.isBuilt }, { it.origin.offset(8, 8, 8).distSqr(center) })).take(MAX_WAITING - waiting)) {
            entry.isDirty = false
            entry.isWaiting = true
            // never the same twice, as an entry can be dropped and come back while its mesh is being made
            entry.version = ++lastVersion
            entry.meshedChanges = entry.changes
            entry.changes = null
            waiting++
            mesher.submit(entry.key, entry.version, regions.createRegion(level, entry.key))
        }
    }

    /** A section without blocks needs no mesh. Returns whether that is the case. */
    private fun skipAir(entry: Entry): Boolean {
        val chunk = level.getChunk(SectionPos.x(entry.key), SectionPos.z(entry.key))

        if (!chunk.getSection(chunk.getSectionIndexFromSectionY(SectionPos.y(entry.key))).hasOnlyAir()) {
            return false
        }

        sceneChanged = sceneChanged || entry.structures.isNotEmpty()
        surfaces?.clear(entry.key, entry.changes)
        entry.release()
        entry.isDirty = false
        entry.isBuilt = true
        buildVersion++
        entry.changes = null
        // a mesh of what was there before could still be on its way
        entry.version = ++lastVersion
        hasSkipped = true
        return true
    }

    /** Meshing reads the blocks around a section too, and would take missing ones for air. */
    private fun hasNeighbours(key: Long): Boolean {
        for (x in -1..1) {
            for (z in -1..1) {
                if (!level.chunkSource.hasChunk(SectionPos.x(key) + x, SectionPos.z(key) + z)) {
                    return false
                }
            }
        }

        return true
    }

    /** Records the work of this frame. [origin] is what every position in the structure is relative to. */
    fun record(commands: VkCommandBuffer, origin: BlockPos) {
        sceneChanged = structures.compact(commands) || sceneChanged

        val built = mutableListOf<Entry>()
        val meshes = mutableListOf<SectionMesh>()

        for (result in mesher.takeFinished(MAX_BUILDS_PER_FRAME)) {
            val entry = entries[result.section]
            waiting--

            if (entry == null || entry.version != result.version) {
                result.mesh.free()
                continue
            }

            entry.isWaiting = false
            built.add(entry)
            meshes.add(result.mesh)
        }

        if (meshes.isNotEmpty()) {
            val sections = structures.build(commands, meshes + meshes.map { it.plants ?: SectionMesh.empty() })

            built.forEachIndexed { index, entry ->
                entry.structures.forEach { it.release() }
                entry.section = sections[index]
                entry.plants = sections[meshes.size + index]
                entry.isBuilt = true
            }

            built.forEachIndexed { index, entry ->
                surfaces?.replace(commands, entry.key, meshes[index].surfaces ?: SectionSurfaces.EMPTY, entry.meshedChanges)
            }

            sceneChanged = true
            buildVersion++
            lastBuild = now
        }

        if (sceneChanged) {
            val placements = entries.values.filter { it.isWanted }.flatMap { entry ->
                listOfNotNull(
                    entry.section?.let { AccelerationStructures.Placement(it, entry.origin, surfaces?.address(entry.key) ?: 0L, AccelerationStructures.MASK_TERRAIN) },
                    entry.plants?.let { AccelerationStructures.Placement(it, entry.origin, 0L, AccelerationStructures.MASK_PLANTS) }
                )
            }
            structures.buildScene(commands, placements, origin)
            sceneChanged = false
            sceneBuilds++
        }
    }

    /** Call after [record], which can have added what a light was waiting for. */
    fun updateReadiness() {
        hasSkipped = false
        lights.forEachIndexed { index, light ->
            val traced = tracedLights.getValue(light)
            traced.isReady = index < chosen && traced.sections.all { entries[it]?.isBuilt == true }
        }
    }

    /** Whether a section shows its blocks. True above and below the world, where there are none. */
    fun isBuilt(x: Int, y: Int, z: Int) = y !in sectionsY || entries[SectionPos.asLong(x, y, z)]?.isBuilt == true

    /** Whether nothing is left to do until something changes. */
    val isSettled: Boolean
        get() = waiting == 0 && !sceneChanged && !structures.hasCompactionWaiting() &&
            entries.values.none { it.isWanted && it.isDirty && hasNeighbours(it.key) } &&
            entries.values.all { entry -> entry.structures.all { it.isFinalSize } }

    fun describe(): String {
        val sections = entries.values.flatMap { it.structures }
        val structureBytes = sections.sumOf { it.structureBytes() }
        val builtBytes = sections.sumOf { it.builtSize }

        return "lights=${lights.count(::isReady)}/${lights.size} sections=${sections.size} empty=${entries.values.count { it.structures.isEmpty() }} " +
            "quads=${sections.sumOf { it.quads }} structures=${structureBytes / 1024} KB (before compaction ${builtBytes / 1024} KB) " +
            "shading=${sections.sumOf { it.shadingBytes() } / 1024} KB meshed=${mesher.meshed()} " +
            "averageMesh=${"%.2f".format(mesher.averageMilliseconds())} ms sceneBuilds=$sceneBuilds"
    }

    override fun close() {
        entries.values.forEach { it.release() }
        entries.clear()
        mesher.close()
    }
}
