package com.thenathe.vibrancyvulkanized.ambient

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.logging.LogUtils
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.textures.FilterMode
import com.thenathe.vibrancyvulkanized.GlobalIllumination
import com.thenathe.vibrancyvulkanized.VanillaLightMode
import com.thenathe.vibrancyvulkanized.VibrancySettings
import com.thenathe.vibrancyvulkanized.render.LightFrame
import com.thenathe.vibrancyvulkanized.rt.LightSources
import com.thenathe.vibrancyvulkanized.rt.RayTracing
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.caffeinemc.mods.sodium.client.render.chunk.LocalSectionIndex
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.SectionPos
import net.minecraft.util.LightCoordsUtil
import net.typho.vibrancy.BlockLightType
import net.typho.vibrancy.SkyLight
import net.typho.vibrancy.Vibrancy
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Smooth vanilla light and global illumination. Both come from a volume around the camera with one value per block, which
 * the terrain shader reads for every pixel, see [AmbientTerrain]. While both are off none of this exists.
 *
 * Everything here runs on the render thread. The light itself is worked out by an [AmbientWorker].
 */
object AmbientLight {
    private val LOGGER = LogUtils.getLogger()

    /** Sections around the camera's own that are lit. One more is known, as light comes from next to them. */
    private const val RADIUS = 7
    private const val RADIUS_Y = 5

    /** Blocks from the camera at which each effect has faded out. */
    private const val LEVELS_END = RADIUS * 16f
    private const val BOUNCE_END = RADIUS * 16f
    private const val FADE_LENGTH = 16f
    /** Bounced light is weak next to the game's own. This makes up for that. */
    const val BOUNCE_GAIN = 4.5f

    /**
     * What the sun adds is small only because the game already draws lit ground at full brightness, but that brightness
     * bounces as well. At night the game draws it darker, which is taken into account.
     */
    private const val SUN_GAIN = 8f

    private const val SNAPSHOT_NANOSECONDS = 700_000L
    /** How often chunks that haven't arrived yet are looked for. */
    private const val SEARCH_NANOSECONDS = 50_000_000L
    private const val UPLOADS_PER_FRAME = 24
    private const val MAX_BROUGHT_BACK = 128
    private const val FADE_IN_SECONDS = 0.3f

    /** The sun has to turn by this much, or change its brightness by [SUN_CHANGE], before its light is worked out again. */
    private const val SUN_ANGLE_COSINE = 0.9962f // 5 degrees
    private const val SUN_CHANGE = 0.06f
    private const val SUN_CHANGE_NANOSECONDS = 250_000_000L

    private class Section(val pos: SectionPos) {
        var isKnown = false
        var isWanted = false
        var tile = -1
        var strength = 0f
        var levels: ByteArray? = null
        var bounce: ByteArray? = null
        /** There was no tile for it. Its light has to be worked out again once there is. */
        var isLeftOut = false
    }

    private var level: ClientLevel? = null
    private var worker: AmbientWorker? = null
    private var atlas: AmbientAtlas? = null
    private val sections = Long2ObjectOpenHashMap<Section>()
    private val dirty = LongOpenHashSet()
    private var missing = listOf<Section>()
    private var nextMissing = 0
    private var center: SectionPos? = null
    private var options: AmbientOptions? = null
    private var raytracedLights: Any? = null
    private var subtleLights: Any? = null
    private var hasFailed = false
    private var lastFrame = 0L
    private var sunChangeStart = 0L

    /** What the terrain is drawn with in this frame. */
    var isSmooth = false
        private set
    var hasBounce = false
        private set
    /** Whether rays have a say in the bounced light. */
    val isTraced: Boolean
        get() = hasBounce && TracedIllumination.light != null

    // debug info
    var uploads = 0L
        private set

    val isSettled: Boolean
        get() = worker?.isIdle == true && dirty.isEmpty() && nextMissing >= missing.size && sections.values.all { it.tile < 0 || it.strength >= 1f }

    fun describe(): String {
        val worker = worker ?: return "off"
        val atlas = atlas ?: return "off"
        val average = if (worker.solved == 0) 0.0 else worker.solveNanoseconds / 1e6 / worker.solved
        return "sections=${sections.size} tiles=${atlas.usedTiles}/${AmbientAtlas.TILES} textures=${atlas.bytes / 1024} KB " +
            "solved=${worker.solved} average=${"%.2f".format(average)} ms uploads=$uploads"
    }

    /** For everything that happens outside of render passes. */
    fun prepare(frame: LightFrame, manager: RenderSectionManager) {
        val level = Minecraft.getInstance().level
        val wantsSmooth = VibrancySettings.vanillaLight == VanillaLightMode.SMOOTH
        val wantsBounce = VibrancySettings.globalIllumination != GlobalIllumination.OFF

        if (wantsSmooth || wantsBounce) {
            TerrainShader.reportOwner()
        }

        if (level == null || (!wantsSmooth && !wantsBounce) || hasFailed || AmbientTerrain.isUnavailable) {
            stop()
            return
        }

        // light files were loaded again
        if (this.level !== level || raytracedLights !== BlockLightType.Raytraced.registry || subtleLights !== BlockLightType.Subtle.registry) {
            stop()
        }

        this.level = level
        raytracedLights = BlockLightType.Raytraced.registry
        subtleLights = BlockLightType.Subtle.registry

        val worker = worker ?: AmbientWorker(level.minSectionY..level.maxSectionY).also { worker ->
            this.worker = worker
            var reader: BlockKindReader? = null
            unpack = { solver, key, snapshot ->
                solver.put(key, snapshot.unpack(reader ?: BlockKindReader(solver.kinds).also { reader = it }))
            }
        }

        worker.failure?.let {
            LOGGER.error("(Vibrancy) Smooth vanilla light and global illumination are off until the game is restarted: {}", it.toString())
            hasFailed = true
            stop()
            return
        }

        val atlas = atlas ?: AmbientAtlas().also { atlas = it }
        atlas.setUsed(wantsSmooth, wantsBounce)

        updateOptions(worker, wantsSmooth, wantsBounce)
        updateCenter(worker, level, SectionPos.of(frame.camera.intX shr 4, frame.camera.intY shr 4, frame.camera.intZ shr 4))
        markVisible(worker, manager)

        if (VibrancySettings.globalIllumination == GlobalIllumination.RAY_TRACED) {
            TracedIllumination.update(
                frame,
                LightSources(options?.sun, options?.lightBrightness ?: 0f, options?.glowBrightness ?: 0f)
            ) { sections[it]?.isWanted == true }
        } else {
            TracedIllumination.stop()
        }

        takeSnapshots(worker, level)
        takeResults(worker, atlas)
        fadeIn(atlas)
        atlas.uploadTable()
        atlas.writeUniforms(
            Math.floorMod(frame.camera.intX, AmbientAtlas.TABLE_WIDTH * 16).toFloat(),
            Math.floorMod(frame.camera.intY, AmbientAtlas.TABLE_HEIGHT * 16).toFloat(),
            Math.floorMod(frame.camera.intZ, AmbientAtlas.TABLE_WIDTH * 16).toFloat(),
            VibrancySettings.globalIlluminationStrength * AmbientSolver.MAX_BOUNCE * BOUNCE_GAIN,
            LEVELS_END,
            BOUNCE_END,
            1f / FADE_LENGTH,
            0f,
            address = TracedIllumination.light?.table ?: 0L
        )

        isSmooth = wantsSmooth
        hasBounce = wantsBounce
    }

    private var unpack: (AmbientSolver, Long, SectionSnapshot) -> Unit = { _, _, _ -> }

    private fun updateOptions(worker: AmbientWorker, smooth: Boolean, bounce: Boolean) {
        val new = AmbientOptions(
            smooth,
            bounce,
            if (VibrancySettings.raytracedLightsEnabled) VibrancySettings.raytracedLightBrightness else 0f,
            if (VibrancySettings.subtleLightsEnabled) VibrancySettings.subtleLightBrightness else 0f,
            if (bounce) currentSun() else null
        )

        if (new != options) {
            val old = options
            options = new

            // the texture of a part that was off is new and has nothing in it
            val isPartNew = old != null && ((smooth && !old.smooth) || (bounce && !old.bounce))

            sections.values.forEach { section ->
                // only a new part makes the worker send light again, without one the tiles have to stay
                if (isPartNew) freeTile(section)
                if (!smooth) section.levels = null
                if (!bounce) section.bounce = null
            }

            worker.submit { it.setOptions(new) }
        }
    }

    /** The last one that was used, unless it has changed enough to be seen. */
    private fun currentSun(): VoxelSun? {
        // an End flash is over before its light could be worked out
        if (!SkyLight.isRendered() || level?.dimensionType()?.hasEndFlashes() == true) {
            return null
        }

        val old = options?.sun

        val skyBrightness = Minecraft.getInstance().gameRenderer.gameRenderState().lightmapRenderState.skyFactor
        val direction = SkyLight.getLightDirection()
        val color = Vector3f(SkyLight.getLightColor()).mul(SUN_GAIN * skyBrightness)

        if (old != null) {
            val cosine = old.x * direction.x + old.y * direction.y + old.z * direction.z
            val change = max(abs(old.red - color.x), max(abs(old.green - color.y), abs(old.blue - color.z)))

            if (cosine >= SUN_ANGLE_COSINE && change <= max(old.red, max(old.green, old.blue)) * SUN_CHANGE) {
                sunChangeStart = 0L
                return old
            }

            // lightning is over before its light could be worked out as well
            if (sunChangeStart == 0L) {
                sunChangeStart = System.nanoTime()
            }

            if (System.nanoTime() - sunChangeStart < SUN_CHANGE_NANOSECONDS) {
                return old
            }

            sunChangeStart = 0L
        }

        return VoxelSun(direction.x, direction.y, direction.z, color.x, color.y, color.z).takeUnless { it.isDark }
    }

    private fun isInRange(pos: SectionPos, center: SectionPos, margin: Int) =
        abs(pos.x - center.x) <= RADIUS + margin && abs(pos.y - center.y) <= RADIUS_Y + margin && abs(pos.z - center.z) <= RADIUS + margin

    private fun updateCenter(worker: AmbientWorker, level: ClientLevel, center: SectionPos) {
        if (this.center == center) {
            return
        }

        this.center = center
        worker.submit { it.setCenter(center.asLong()) }

        sections.values.removeIf { section ->
            val isInRange = isInRange(section.pos, center, 1)

            // places in the table have to be free before another section gets there
            if (!isInRange(section.pos, center, 0) && section.tile >= 0) {
                freeTile(section)
                forget(section)
                section.isLeftOut = true
            }

            if (!isInRange) {
                val key = section.pos.asLong()
                worker.submit { it.remove(key) }
            }

            !isInRange
        }

        for (x in -RADIUS - 1..RADIUS + 1) {
            for (z in -RADIUS - 1..RADIUS + 1) {
                for (y in -RADIUS_Y - 1..RADIUS_Y + 1) {
                    if (center.y + y in level.minSectionY..level.maxSectionY) {
                        val pos = center.offset(x, y, z)
                        sections.computeIfAbsent(pos.asLong()) { Section(pos) }
                    }
                }
            }
        }

        findMissing()
        bringBack(worker, center)
    }

    /** Gives sections without a tile another chance, if they are closer now than some that have one. */
    private fun bringBack(worker: AmbientWorker, center: SectionPos) {
        val atlas = atlas ?: return
        val worst = if (atlas.usedTiles < AmbientAtlas.TILES) {
            Double.MAX_VALUE
        } else {
            sections.values.filter { it.tile >= 0 }.maxOfOrNull { rank(it, center) } ?: return
        }

        val keys = sections.values
            .filter { it.isLeftOut && isInRange(it.pos, center, 0) && rank(it, center) < worst }
            .sortedBy { rank(it, center) }
            .take(MAX_BROUGHT_BACK)
            .map { it.pos.asLong() }

        if (keys.isNotEmpty()) {
            worker.submit { solver -> keys.forEach(solver::redo) }
        }
    }

    /** Tiles go to the sections with the lowest. */
    private fun rank(section: Section, center: SectionPos) = section.pos.distSqr(center) + if (section.isWanted) 0.0 else 1000.0

    private fun findMissing() {
        val center = center ?: return
        missing = sections.values.filterNot { it.isKnown }.sortedBy { it.pos.distSqr(center) }
        nextMissing = 0
    }

    /** What is on screen goes first. */
    private fun markVisible(worker: AmbientWorker, manager: RenderSectionManager) {
        val found = LongOpenHashSet()
        var hasLeftOut = false

        for (translucent in booleanArrayOf(false, true)) {
            for (list in manager.renderLists.iterator(translucent)) {
                val region = list.region
                val indices = list.sectionsWithGeometryIterator(translucent) ?: continue

                while (indices.hasNext()) {
                    val index = indices.nextByteAsInt()
                    val section = sections[SectionPos.asLong(
                        region.chunkX + LocalSectionIndex.unpackX(index),
                        region.chunkY + LocalSectionIndex.unpackY(index),
                        region.chunkZ + LocalSectionIndex.unpackZ(index)
                    )] ?: continue

                    if (!section.isWanted && section.isKnown) {
                        section.isWanted = true
                        found.add(section.pos.asLong())
                        hasLeftOut = hasLeftOut || section.isLeftOut
                    }
                }
            }
        }

        if (!found.isEmpty()) {
            worker.submit { solver -> found.forEach(solver::setWanted) }

            if (hasLeftOut) {
                bringBack(worker, center ?: return)
            }
        }
    }

    /** Called whenever something in a section looks different, which includes its light. */
    @JvmStatic
    fun sectionChanged(x: Int, y: Int, z: Int) {
        RayTracing.sectionChanged(x, y, z)

        if (worker != null) {
            val section = sections[SectionPos.asLong(x, y, z)] ?: return

            if (section.isKnown) {
                dirty.add(section.pos.asLong())
            }
        }
    }

    private fun takeSnapshots(worker: AmbientWorker, level: ClientLevel) {
        val end = System.nanoTime() + SNAPSHOT_NANOSECONDS

        // changes all at once, or the light of one would be worked out without the other
        if (!dirty.isEmpty()) {
            for (key in dirty) {
                sections[key]?.let { takeSnapshot(worker, level, it) }
            }

            dirty.clear()
        }

        var hasSkipped = false

        while (nextMissing < missing.size && System.nanoTime() < end) {
            val section = missing[nextMissing++]

            if (!section.isKnown && !takeSnapshot(worker, level, section)) {
                hasSkipped = true
            }
        }

        if (nextMissing >= missing.size && (hasSkipped || missing.any { !it.isKnown })) {
            // not by the game's time, which can be stopped
            if (System.nanoTime() - lastSearch > SEARCH_NANOSECONDS) {
                lastSearch = System.nanoTime()
                findMissing()
            }
        }
    }

    private var lastSearch = 0L

    private fun takeSnapshot(worker: AmbientWorker, level: ClientLevel, section: Section): Boolean {
        if (!level.chunkSource.hasChunk(section.pos.x, section.pos.z)) {
            return false
        }

        val key = section.pos.asLong()
        val snapshot = SectionSnapshot.take(level, section.pos)
        val unpack = unpack
        section.isKnown = true
        worker.submit { unpack(it, key, snapshot) }
        return true
    }

    private fun takeResults(worker: AmbientWorker, atlas: AmbientAtlas) {
        val center = center ?: return

        repeat(UPLOADS_PER_FRAME) {
            val result = worker.takeResult() ?: return
            val section = sections[result.section] ?: return@repeat

            val isComplete = (result.levels != null || options?.smooth != true) && (result.bounce != null || options?.bounce != true)

            if (isInRange(section.pos, center, 0) && (isComplete || !section.isLeftOut)) {
                if (options?.smooth == true) result.levels?.let { section.levels = it }
                if (options?.bounce == true) result.bounce?.let { section.bounce = it }

                if (section.tile < 0) {
                    section.tile = allocateTile(atlas, section, center)
                    section.strength = 0f
                    section.isLeftOut = section.tile < 0

                    if (section.isLeftOut) {
                        forget(section)
                    } else {
                        upload(atlas, section, section.levels ?: nothing, section.bounce ?: nothing)
                    }
                } else {
                    upload(atlas, section, result.levels, result.bounce)
                }
            }
        }
    }

    private val nothing = ByteArray(AmbientTile.BYTES)

    private fun upload(atlas: AmbientAtlas, section: Section, levels: ByteArray?, bounce: ByteArray?) {
        if (section.tile >= 0) {
            levels?.let { atlas.writeLevels(section.tile, it) }
            bounce?.let { atlas.writeBounce(section.tile, it) }
            uploads++
        }
    }

    /** Takes the tile of a section further away if all are in use. */
    private fun allocateTile(atlas: AmbientAtlas, section: Section, center: SectionPos): Int {
        val tile = atlas.allocate()

        if (tile >= 0) {
            return tile
        }

        val last = sections.values.filter { it.tile >= 0 }.maxByOrNull { rank(it, center) } ?: return -1

        if (rank(last, center) <= rank(section, center)) {
            return -1
        }

        freeTile(last)
        forget(last)
        last.isLeftOut = true
        return atlas.allocate()
    }

    private fun forget(section: Section) {
        section.levels = null
        section.bounce = null
    }

    private fun freeTile(section: Section) {
        if (section.tile >= 0) {
            atlas?.free(section.tile)
            atlas?.setEntry(AmbientAtlas.tableIndex(section.pos.x, section.pos.y, section.pos.z), -1, 0f)
            section.tile = -1
            section.strength = 0f
        }
    }

    /** New sections fade in instead of popping up. Changes to them show at once. */
    private fun fadeIn(atlas: AmbientAtlas) {
        val now = System.nanoTime()
        val step = min((now - lastFrame) / 1e9f, 0.1f) / FADE_IN_SECONDS
        lastFrame = now

        for (section in sections.values) {
            if (section.tile >= 0 && section.strength < 1f) {
                section.strength = min(section.strength + step, 1f)
                atlas.setEntry(AmbientAtlas.tableIndex(section.pos.x, section.pos.y, section.pos.z), section.tile, section.strength)
            }
        }
    }

    fun bind(pass: RenderPass) {
        val atlas = atlas ?: return
        val nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
        val linear = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)

        pass.setUniform("u_Ambient", atlas.uniforms.slice())
        pass.setUniform("u_AmbientTable", atlas.tableView, nearest)
        atlas.levels?.let { pass.setUniform("u_AmbientLevels", it, linear) }
        atlas.bounce?.let { pass.setUniform("u_AmbientBounce", it, linear) }

        if (isTraced) {
            TracedIllumination.light?.let { pass.setUniform("u_TracedLight", it.texture, linear) }
        }
    }

    /**
     * The light coordinates of something that isn't terrain, from the same volume. [coords] is what the game gives it, which
     * is kept where nothing is known. Bounced light has no colour here, it only makes things brighter. [bounceShare] is how
     * much of it to add.
     */
    @JvmStatic
    @JvmOverloads
    fun lightCoords(x: Double, y: Double, z: Double, coords: Int, bounceShare: Float = 1f): Int {
        if (!isSmooth && !hasBounce) {
            return coords
        }

        val section = sections[SectionPos.asLong(
            SectionPos.blockToSectionCoord(x),
            SectionPos.blockToSectionCoord(y),
            SectionPos.blockToSectionCoord(z)
        )] ?: return coords

        val localX = (x - section.pos.minBlockX()).toFloat()
        val localY = (y - section.pos.minBlockY()).toFloat()
        val localZ = (z - section.pos.minBlockZ()).toFloat()
        var block = LightCoordsUtil.smoothBlock(coords).toFloat()
        var sky = LightCoordsUtil.smoothSky(coords).toFloat()

        // at full strength things light themselves
        if (isSmooth && block < 240f) {
            section.levels?.let { levels ->
                val weight = AmbientSampler.sample(levels, localX, localY, localZ, sampled)

                if (weight > 0.05f) {
                    block += (AmbientSampler.shapeBlockLevel(sampled[0]) * 240f - block) * section.strength
                    sky += (sampled[1] * 240f - sky) * section.strength
                }
            }
        }

        if (hasBounce) {
            section.bounce?.let { bounce ->
                if (AmbientSampler.sampleNearSurface(bounce, localX, localY, localZ, sampled)) {
                    val brightness = (sampled[0] * 0.3f + sampled[1] * 0.59f + sampled[2] * 0.11f) *
                        AmbientSolver.MAX_BOUNCE * BOUNCE_GAIN * VibrancySettings.globalIlluminationStrength * section.strength * bounceShare
                    block = AmbientSampler.addBrightness(block / 240f, brightness) * 240f
                }
            }
        }

        return LightCoordsUtil.smoothPack(block.roundToInt().coerceIn(0, 240), sky.roundToInt().coerceIn(0, 240))
    }

    private val sampled = FloatArray(3)

    /** Goes back to how the game draws everything. */
    fun stop() {
        isSmooth = false
        hasBounce = false
        TracedIllumination.stop()

        if (worker == null && atlas == null) {
            return
        }

        worker?.close()
        worker = null
        atlas?.close()
        atlas = null
        sections.clear()
        dirty.clear()
        missing = listOf()
        nextMissing = 0
        center = null
        options = null
        level = null
        raytracedLights = null
        subtleLights = null
    }
}
