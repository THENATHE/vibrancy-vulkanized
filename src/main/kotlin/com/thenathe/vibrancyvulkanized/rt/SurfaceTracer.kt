package com.thenathe.vibrancyvulkanized.rt

import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.commands.RenderPassDescriptor
import com.mojang.renderpearl.api.pipeline.BindGroupLayout
import com.mojang.renderpearl.api.pipeline.BlendFactor
import com.mojang.renderpearl.api.pipeline.BlendFunction
import com.mojang.renderpearl.api.pipeline.ColorTargetState
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology
import com.mojang.renderpearl.api.pipeline.RenderPassLayout
import com.mojang.renderpearl.api.pipeline.UniformType
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTexture
import com.mojang.renderpearl.api.textures.GpuTextureView
import com.thenathe.vibrancyvulkanized.render.LightPipelines
import com.thenathe.vibrancyvulkanized.render.PushConstants
import it.unimi.dsi.fastutil.floats.FloatArrayList
import it.unimi.dsi.fastutil.ints.IntArrayList
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.TextureAtlas
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.util.Mth
import net.typho.vibrancy.Vibrancy
import org.joml.Vector4f
import org.lwjgl.system.MemoryUtil

/** A lamp in the section at [section] and how far it is from the one that it is wanted for, squared. */
internal class TracedLamp(val section: SectionPos, val lamp: SectionSurfaces.Lamp, val distance: Float)

/**
 * Sends rays from surfaces with fragment shaders that draw into textures, as the game's rendering API has no compute
 * shaders. The work of a frame is collected first and then drawn by [draw], in this order:
 *
 * 1. How brightly lamps and the sun shine on a surface, and its colour. One texel for each surface.
 * 2. What it sends out when light from other surfaces is added, once for each further bounce. One texel as well. Each time
 *    has a texture of its own that is worked out from the last, so that it doesn't matter which surface is done first.
 * 3. Rays from every texel of a page, which bring back the light of the surfaces they hit.
 * 4. The pages that are drawn, which are those of 3 without the pattern of the rays.
 */
internal class SurfaceTracer(private val memory: DeviceMemory) : AutoCloseable {
    companion object {
        /** Texels along each side of a surface. The outer ones are right at its edges, so that surfaces next to each other meet. */
        const val PAGE_SIZE = 5
        private const val ATLAS_SIZE = 2048
        private const val PAGES_PER_ROW = ATLAS_SIZE / PAGE_SIZE
        const val PAGES = PAGES_PER_ROW * PAGES_PER_ROW

        /** Of the textures with one texel for each surface. */
        private const val SINGLE_WIDTH = 512
        private const val SINGLE_HEIGHT = (PAGES + SINGLE_WIDTH - 1) / SINGLE_WIDTH

        // Few at a time, as those of one pixel are sent one after the other. Many pixels at once are what graphics cards are good at
        private const val RAYS_PER_TEXEL = 16
        const val GATHER_RAYS = PAGE_SIZE * PAGE_SIZE * RAYS_PER_TEXEL
        private const val RAYS_PER_BOUNCE_TEXEL = 2
        private const val BOUNCE_RAYS = PAGE_SIZE * PAGE_SIZE * RAYS_PER_BOUNCE_TEXEL
        private const val SUN_RAYS = 16
        private const val LAMP_RAYS = 4

        private const val JOB_INTS = 12
        private const val LAMP_FLOATS = 8
        const val NO_LAMPS = 0

        /** Texels for each side of an entity. One with all the rays would keep the whole frame waiting for it. */
        private const val ENTITY_SIDE_WIDTH = 4
        /** One row for each entity, with its six sides after each other. */
        private const val ENTITY_WIDTH = 6 * ENTITY_SIDE_WIDTH
        const val MAX_ENTITIES = 256
        private const val RAYS_PER_ENTITY_SIDE = 64

        private val lightLayout = RenderPassLayout.simple("Vibrancy surface light", GpuFormat.RGBA16_FLOAT, GpuFormat.RGBA8_UNORM)
        private val floatLayout = RenderPassLayout.simple("Vibrancy surfaces", GpuFormat.RGBA16_FLOAT)

        private fun textures(vararg names: String): BindGroupLayout =
            BindGroupLayout.builder().also { builder -> names.forEach { builder.withUniform(it, UniformType.COMBINED_IMAGE_SAMPLER) } }.build()

        private fun pipeline(name: String, variant: String, textures: BindGroupLayout, configure: RenderPipeline.Builder.() -> Unit): RenderPipeline =
            RenderPipeline.builder()
                .withLocation(Vibrancy.id("traced_surfaces/$name$variant"))
                .withVertexShader(Vibrancy.id("traced_surfaces/pages"))
                .withFragmentShader(Vibrancy.id("traced_surfaces/$name"))
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .withBindGroupLayout(textures)
                .withShaderDefine("PAGE_SIZE", PAGE_SIZE)
                .withShaderDefine("PAGES_PER_ROW", PAGES_PER_ROW)
                .withShaderDefine("SINGLE_WIDTH", SINGLE_WIDTH)
                .withCull(false)
                .withPushConstantSize(4 * PushConstants.VEC4)
                .apply(configure)
                .build()

        private fun RenderPipeline.Builder.singleTexels() {
            withShaderDefine("SINGLE_TEXEL")
            withShaderDefine("TARGET_WIDTH", SINGLE_WIDTH)
            withShaderDefine("TARGET_HEIGHT", SINGLE_HEIGHT)
        }

        private val lightPipeline = pipeline("light", "", textures("u_BlockTex", "u_TransmissionTex")) {
            singleTexels()
            withShaderDefine("SUN_RAYS", SUN_RAYS)
            withShaderDefine("LAMP_RAYS", LAMP_RAYS)
            withColorTargetState(0, ColorTargetState.DEFAULT)
            withColorTargetState(1, ColorTargetState.DEFAULT)
        }

        private fun RenderPipeline.Builder.pages() {
            withShaderDefine("TARGET_WIDTH", ATLAS_SIZE)
            withShaderDefine("TARGET_HEIGHT", ATLAS_SIZE)
        }

        private fun RenderPipeline.Builder.gather() {
            pages()
            withShaderDefine("RAYS_PER_TEXEL", RAYS_PER_TEXEL)
            withShaderDefine("ROUNDS", TracedSurfaces.ROUNDS)
        }

        private val gatherTextures = textures("u_TransmissionTex", "u_RadianceTex")
        private val blend = ColorTargetState(BlendFunction(BlendFactor.ONE, BlendFactor.ONE_MINUS_SRC_ALPHA))
        private val bouncePipeline = pipeline("bounce", "", textures("u_TransmissionTex", "u_RadianceTex", "u_DirectTex", "u_AlbedoTex")) {
            singleTexels()
            withShaderDefine("BOUNCE_RAYS", RAYS_PER_BOUNCE_TEXEL)
            withColorTargetState(ColorTargetState.DEFAULT)
        }
        private val gatherPipeline = pipeline("gather", "/replace", gatherTextures) {
            gather()
            withColorTargetState(ColorTargetState.DEFAULT)
        }
        private val gatherMorePipeline = pipeline("gather", "/blend", gatherTextures) {
            gather()
            withColorTargetState(blend)
        }
        private val entityPipeline = pipeline("entity", "", gatherTextures) {
            withShaderDefine("ENTITY_WIDTH", ENTITY_WIDTH)
            withShaderDefine("ENTITY_SIDE_WIDTH", ENTITY_SIDE_WIDTH)
            withShaderDefine("TARGET_WIDTH", ENTITY_WIDTH)
            withShaderDefine("TARGET_HEIGHT", MAX_ENTITIES)
            withColorTargetState(blend)
        }
        private val filterPipeline = pipeline("filter", "/replace", textures("u_GatheredTex")) {
            pages()
            withShaderDefine("FILTER")
            withColorTargetState(ColorTargetState.DEFAULT)
        }
        private val fadePipeline = pipeline("filter", "/blend", textures("u_GatheredTex")) {
            pages()
            withShaderDefine("FILTER")
            withColorTargetState(blend)
        }
    }

    private class Target(name: String, format: GpuFormat, width: Int, height: Int) : AutoCloseable {
        val texture: GpuTexture = RenderSystem.getDevice().createTexture(
            name,
            GpuTexture.USAGE_RENDER_ATTACHMENT or GpuTexture.USAGE_TEXTURE_BINDING or GpuTexture.USAGE_COPY_DST,
            format,
            width,
            height,
            1,
            1
        )
        val view: GpuTextureView = RenderSystem.getDevice().createTextureView(texture)
        val bytes = width.toLong() * height * format.blockSize()

        init {
            RenderSystem.getDevice().createCommandEncoder().clearColorTexture(texture, Vector4f(0f))
        }

        override fun close() {
            view.close()
            texture.close()
        }
    }

    /** What positions in the structure are relative to. Has to be set before work is asked for. */
    var origin: BlockPos = BlockPos.ZERO

    /** The `Job` structs of traced_pages.glsl. */
    private inner class Jobs {
        val data = IntArrayList()

        val count: Int
            get() = data.size / JOB_INTS

        fun add(section: SectionPos, surface: SectionSurfaces.Surface, round: Int, index: Int, surfaces: Long, lamps: Int, weight: Float, rays: Int) {
            add(
                section.minBlockX() - origin.x + (surface.cell and 15),
                section.minBlockY() - origin.y + (surface.cell shr 8),
                section.minBlockZ() - origin.z + (surface.cell shr 4 and 15),
                surface.side or (surface.depth shl 8) or (round shl 16),
                surface.page,
                index,
                surfaces,
                lamps,
                weight,
                rays
            )
        }

        fun add(x: Int, y: Int, z: Int, place: Int, page: Int, index: Int, surfaces: Long, lamps: Int, weight: Float, rays: Int) {
            data.add(x)
            data.add(y)
            data.add(z)
            data.add(place)
            data.add(page)
            data.add(index)
            data.add(surfaces.toInt())
            data.add((surfaces ushr 32).toInt())
            data.add(lamps)
            data.add(weight.toRawBits())
            data.add(rays)
            data.add(0)
        }
    }

    private val gathered = Target("Bounced light on surfaces", GpuFormat.RGBA16_FLOAT, ATLAS_SIZE, ATLAS_SIZE)
    private val direct = Target("Direct light on surfaces", GpuFormat.RGBA16_FLOAT, SINGLE_WIDTH, SINGLE_HEIGHT)
    private val albedo = Target("Colour of surfaces", GpuFormat.RGBA8_UNORM, SINGLE_WIDTH, SINGLE_HEIGHT)
    /** With one more bounce in each. */
    private val radiance = List(TracedSurfaces.BOUNCES) { Target("Light from surfaces $it", GpuFormat.RGBA16_FLOAT, SINGLE_WIDTH, SINGLE_HEIGHT) }
    private val filtered = Target("Bounced light to draw", GpuFormat.RGBA16_FLOAT, ATLAS_SIZE, ATLAS_SIZE)

    private val entities = Target("Bounced light on entities", GpuFormat.RGBA16_FLOAT, ENTITY_WIDTH, MAX_ENTITIES)

    private val lit = Jobs()
    private val bounced = List(TracedSurfaces.BOUNCES) { Jobs() }
    private val gatheredFirst = Jobs()
    private val gatheredMore = Jobs()
    private val replaced = Jobs()
    private val faded = Jobs()
    private val entitySides = Jobs()
    private val lampData = FloatArrayList()

    val pace = RayPace()
    private val timer = RayTimer(pace)
    private var rays = 0

    private val targets
        get() = listOf(gathered, direct, albedo, filtered, entities) + radiance

    /** The light on surfaces that the terrain shader reads. */
    val view: GpuTextureView
        get() = filtered.view

    val bytes: Long
        get() = targets.sumOf { it.bytes }

    /** Returns what to pass to [light], the place of the first in the list and their number. */
    fun lamps(lamps: List<TracedLamp>, sources: LightSources): Int {
        if (lamps.isEmpty() || sources.lampBrightness <= 0f) {
            return NO_LAMPS
        }

        val first = lampData.size / LAMP_FLOATS

        // more than there is room for in the packed number, which would take some thousand sections in one frame
        if (first + lamps.size > 0xFFFFFF) {
            return NO_LAMPS
        }

        for (light in lamps) {
            val lamp = light.lamp
            lampData.add(light.section.minBlockX() - origin.x + lamp.x())
            lampData.add(light.section.minBlockY() - origin.y + lamp.y())
            lampData.add(light.section.minBlockZ() - origin.z + lamp.z())
            lampData.add(lamp.radius())
            lampData.add(lamp.red() * sources.lampBrightness)
            lampData.add(lamp.green() * sources.lampBrightness)
            lampData.add(lamp.blue() * sources.lampBrightness)
            lampData.add(0f)
        }

        return first shl 8 or lamps.size
    }

    private fun count(rays: Int): Int {
        this.rays += rays
        return rays
    }

    /** Asks for the light that lamps and the sun shine on a surface. Returns the number of rays. */
    fun light(section: SectionPos, surface: SectionSurfaces.Surface, index: Int, surfaces: Long, lamps: Int): Int {
        if (surface.page == SectionSurfaces.NO_PAGE) {
            return 0
        }

        lit.add(section, surface, 0, index, surfaces, lamps, 1f, SUN_RAYS)
        return count((lamps and 0xFF) * LAMP_RAYS + if (surface.sky > 0) SUN_RAYS else 0)
    }

    /** Asks for the light that a surface sends out if the light of others gets to it a [bounce]-th time, from 0. */
    fun bounce(section: SectionPos, surface: SectionSurfaces.Surface, bounce: Int): Int {
        if (surface.page == SectionSurfaces.NO_PAGE) {
            return 0
        }

        bounced[bounce].add(section, surface, 0, 0, 0L, 0, 1f, RAYS_PER_BOUNCE_TEXEL)
        return count(BOUNCE_RAYS)
    }

    /** Asks for the light that a surface gets from others. In the end all rounds count the same. */
    fun gather(section: SectionPos, surface: SectionSurfaces.Surface, round: Int): Int {
        if (surface.page == SectionSurfaces.NO_PAGE) {
            return 0
        }

        (if (round == 0) gatheredFirst else gatheredMore).add(section, surface, round, 0, 0L, 0, 1f / (round + 1), RAYS_PER_TEXEL)
        return count(GATHER_RAYS)
    }

    /** Asks for a page to be drawn from now on the way it is, or a mixture of that and how it was drawn before. */
    fun filter(section: SectionPos, surface: SectionSurfaces.Surface, weight: Float) {
        if (surface.page != SectionSurfaces.NO_PAGE) {
            (if (weight < 1f) faded else replaced).add(section, surface, 0, 0, 0L, 0, weight, 1)
        }
    }

    /** Removes the light that a page has from another surface, so that it is neither drawn nor found by rays. */
    fun empty(section: SectionPos, surface: SectionSurfaces.Surface) {
        if (surface.page != SectionSurfaces.NO_PAGE) {
            lit.add(section, surface, 0, 0, 0L, 0, 1f, 0)
            bounced.forEach { it.add(section, surface, 0, 0, 0L, 0, 1f, 0) }
            replaced.add(section, surface, 0, 0, 0L, 0, 1f, 0)
        }
    }

    /** The light on entities, with a row for each and four columns for each side, in the game's order. */
    val entityView: GpuTextureView
        get() = entities.view

    /** Asks for the light around a point, which counts [weight] next to what is in the [row] already. */
    fun lightEntity(x: Double, y: Double, z: Double, row: Int, weight: Float) {
        val blockX = Mth.floor(x)
        val blockY = Mth.floor(y)
        val blockZ = Mth.floor(z)
        val rest = ((x - blockX) * 1024).toInt() or (((y - blockY) * 1024).toInt() shl 10) or (((z - blockZ) * 1024).toInt() shl 20)

        for (side in 0 until 6) {
            entitySides.add(blockX - origin.x, blockY - origin.y, blockZ - origin.z, side, row * ENTITY_WIDTH + side * ENTITY_SIDE_WIDTH, rest, 0L, 0, weight, RAYS_PER_ENTITY_SIDE)
        }
    }

    /** Draws all that was asked for since the last time. [litSections] is the address of the table that finds surfaces. */
    fun draw(structures: AccelerationStructures, sources: LightSources, litSections: Long) {
        val jobs = listOf(lit) + bounced + listOf(gatheredFirst, gatheredMore, replaced, faded, entitySides)
        val total = jobs.sumOf { it.count }

        if (total == 0) {
            lampData.clear()
            return
        }

        val jobBuffer = memory.upload(total.toLong() * JOB_INTS * Int.SIZE_BYTES, DeviceMemory.STORAGE)
        val lampBuffer = memory.upload((lampData.size.coerceAtLeast(LAMP_FLOATS)).toLong() * Float.SIZE_BYTES, DeviceMemory.STORAGE)
        val addresses = HashMap<Jobs, Long>()
        var offset = 0L

        for (list in jobs) {
            addresses[list] = jobBuffer.address + offset
            MemoryUtil.memIntBuffer(jobBuffer.mapped + offset, list.data.size).put(list.data.elements(), 0, list.data.size)
            offset += list.data.size.toLong() * Int.SIZE_BYTES
        }

        MemoryUtil.memFloatBuffer(lampBuffer.mapped, lampData.size).put(lampData.elements(), 0, lampData.size)

        fun draw(pass: RenderPass, pipeline: RenderPipeline, jobs: Jobs) {
            if (jobs.count == 0) {
                return
            }

            check(LightPipelines.use(pass, pipeline)) { "the graphics driver rejected the shader ${pipeline.location}" }

            val sun = sources.sun
            val constants = PushConstants.begin()

            if (jobs === replaced || jobs === faded) {
                constants
                    .longs(litSections, 0L)
                    .longs(addresses.getValue(jobs), 0L)
                    .vec4(tableOrigin(origin.x), tableOrigin(origin.y), tableOrigin(origin.z), 0f)
            } else {
                constants
                    .longs(structures.sceneAddress(), structures.sectionTableAddress())
                    .longs(addresses.getValue(jobs), lampBuffer.address)
                    .vec4(sun?.x ?: 0f, sun?.y ?: 1f, sun?.z ?: 0f, 0f)
            }

            constants.vec4(sun?.red ?: 0f, sun?.green ?: 0f, sun?.blue ?: 0f, sources.glowBrightness).push(pass)
            pass.draw(jobs.count * 6, 1, 0, 0)
        }

        timer.start()

        if (lit.count > 0) {
            pass("Light on surfaces", lightLayout, direct, albedo) { pass ->
                @Suppress("DEPRECATION")
                pass.setUniform("u_BlockTex", Minecraft.getInstance().textureManager.getTexture(TextureAtlas.LOCATION_BLOCKS).textureView(), nearest)
                pass.setUniform("u_TransmissionTex", transmission, nearest)
                draw(pass, lightPipeline, lit)
            }
        }

        bounced.forEachIndexed { bounce, jobs ->
            if (jobs.count > 0) {
                pass("Light from surfaces", floatLayout, radiance[bounce]) { pass ->
                    pass.setUniform("u_TransmissionTex", transmission, nearest)
                    pass.setUniform("u_RadianceTex", (if (bounce == 0) direct else radiance[bounce - 1]).view, nearest)
                    pass.setUniform("u_DirectTex", direct.view, nearest)
                    pass.setUniform("u_AlbedoTex", albedo.view, nearest)
                    draw(pass, bouncePipeline, jobs)
                }
            }
        }

        if (gatheredFirst.count + gatheredMore.count > 0) {
            pass("Bounced light", floatLayout, gathered) { pass ->
                pass.setUniform("u_TransmissionTex", transmission, nearest)
                pass.setUniform("u_RadianceTex", radiance.last().view, nearest)
                draw(pass, gatherPipeline, gatheredFirst)
                draw(pass, gatherMorePipeline, gatheredMore)
            }
        }

        // while the structure is empty there is nothing to get light from either
        if (entitySides.count > 0 && structures.sceneAddress() != 0L) {
            pass("Bounced light on entities", floatLayout, entities) { pass ->
                pass.setUniform("u_TransmissionTex", transmission, nearest)
                pass.setUniform("u_RadianceTex", radiance.last().view, nearest)
                draw(pass, entityPipeline, entitySides)
            }
        }

        if (replaced.count + faded.count > 0) {
            pass("Bounced light to draw", floatLayout, filtered) { pass ->
                pass.setUniform("u_GatheredTex", gathered.view, nearest)
                draw(pass, filterPipeline, replaced)
                draw(pass, fadePipeline, faded)
            }
        }

        timer.stop(rays)
        rays = 0
        jobBuffer.release()
        lampBuffer.release()
        jobs.forEach { it.data.clear() }
        lampData.clear()
    }

    /** The place of a block in the table of sections, moved up so that everything around it is positive as well. */
    private fun tableOrigin(block: Int) = (Math.floorMod(block, TracedSurfaces.TABLE_PERIOD) + TracedSurfaces.TABLE_PERIOD).toFloat()

    private val nearest
        get() = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
    private val transmission
        get() = Minecraft.getInstance().textureManager.getTexture(Vibrancy.transmissionAtlasLocation).textureView()

    private fun pass(name: String, layout: RenderPassLayout, vararg targets: Target, draw: (RenderPass) -> Unit) {
        val descriptor = RenderPassDescriptor.builder({ name }, layout)
        targets.forEach { descriptor.withAttachment(it.view) }
        RenderSystem.getDevice().createCommandEncoder().createRenderPass(descriptor.build()).use(draw)
    }

    override fun close() {
        timer.close()
        targets.forEach { it.close() }
    }
}
