package com.thenathe.vibrancyvulkanized.rt

import com.mojang.renderpearl.api.textures.GpuTextureView
import com.mojang.renderpearl.backend.vulkan.VulkanDevice
import com.thenathe.vibrancyvulkanized.render.LightFrame
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.typho.vibrancy.storage.RaytracedLight
import org.lwjgl.vulkan.VK12

/**
 * The world as rays see it, shared by the shadows of [RayQueryProvider] and by global illumination. The structure covers
 * the nearest lights, whether they are on screen or not, so that turning around doesn't change it. With [hasSurfaces] it
 * also covers what is around the camera.
 */
internal class TracedScene(private val device: VulkanDevice, val hasSurfaces: Boolean) : AutoCloseable {
    companion object {
        /** How far the camera can get from the origin, in blocks, before everything is placed again. Keeps floats precise. */
        private const val MAX_ORIGIN_DISTANCE = 64
    }

    val memory = DeviceMemory(device)
    val structures = AccelerationStructures(device, memory)
    private var tracer: SurfaceTracer? = null
    private var surfaces: TracedSurfaces? = null

    var terrain: TracedTerrain? = null
        private set
    var origin: BlockPos = BlockPos.ZERO
        private set
    private var hasOrigin = false

    /** Changes when nothing of the old terrain can be traced against any more. */
    var generation = 0
        private set

    /** Brings the structure up to date. Returns whether lights have to be looked at again. */
    fun update(lights: List<RaytracedLight>, frame: LightFrame): Boolean {
        val client = Minecraft.getInstance()
        val level = client.level ?: return false

        if (terrain?.isOutdated(client) == true) {
            closeTerrain()
        }

        if (hasSurfaces && surfaces == null) {
            tracer = tracer ?: SurfaceTracer(memory)
            surfaces = TracedSurfaces(memory)
        }

        val surfaces = surfaces
        val terrain = terrain ?: TracedTerrain(client, level, structures, surfaces).also { terrain = it }
        val cameraSection = SectionPos.of(BlockPos.containing(frame.camera.x, frame.camera.y, frame.camera.z))
        var lightsChanged = terrain.select(lights, cameraSection)

        if (!hasOrigin || origin.distManhattan(cameraSection.origin()) > MAX_ORIGIN_DISTANCE) {
            hasOrigin = true
            origin = cameraSection.origin()
            terrain.originChanged()
            lightsChanged = true
        }

        val hasWork = terrain.update()

        if (surfaces?.needsRecording() == true || hasWork) {
            val encoder = device.createCommandEncoder()
            val commands = encoder.allocateAndBeginTransientCommandBuffer()

            if (hasWork) {
                terrain.record(commands, origin)
            }

            surfaces?.record(commands, level)
            DeviceMemory.check(VK12.vkEndCommandBuffer(commands), "end the ray tracing commands")
            encoder.execute(commands)
        }

        if (hasWork || lightsChanged) {
            terrain.updateReadiness()
            return true
        }

        return false
    }

    /**
     * Sends the rays of this frame for global illumination, after [update]. With [lightEntities] the caller can ask for the
     * light on entities as well, and is told whether any light has changed.
     */
    fun updateSurfaces(camera: BlockPos, sources: LightSources, isVisible: (Long) -> Boolean, lightEntities: (SurfaceTracer, Boolean) -> Unit) {
        val surfaces = surfaces ?: return
        val tracer = tracer ?: return

        tracer.origin = origin
        surfaces.schedule(terrain ?: return, camera, sources, isVisible, tracer)
        lightEntities(tracer, surfaces.raysLastFrame > 0)
        tracer.draw(structures, sources, surfaces.tableAddress)
    }

    /** The light on surfaces and where the table is that finds it. Null as long as there is none. */
    val surfaceLight: GpuTextureView?
        get() = tracer?.view.takeIf { surfaces != null }

    val entityLight: GpuTextureView?
        get() = tracer?.entityView

    val surfaceTable: Long
        get() = surfaces?.tableAddress ?: 0L

    fun blockChanged(pos: BlockPos) {
        terrain?.blockChanged(pos)
    }

    fun lightChanged(section: Long) {
        surfaces?.lightChanged(section)
    }

    fun chunkLoaded(chunkX: Int, chunkZ: Int) {
        terrain?.chunkLoaded(chunkX, chunkZ)
    }

    val isSettled: Boolean
        get() = terrain?.isSettled == true && surfaces?.isSettled != false

    fun describe() = "${terrain?.describe() ?: "no terrain"} total=${memory.liveBytes() / 1024} KB" +
        (surfaces?.let { " ${it.describe()} textures=${(tracer?.bytes ?: 0L) / 1024} KB pace=${"%.1f".format(tracer?.pace?.nanosecondsPerRay() ?: 0f)} ns" } ?: "")

    /** The structure still has the old sections in it until it is built again, and nothing may trace against that. */
    private fun closeTerrain() {
        terrain?.close()
        terrain = null
        surfaces?.close()
        surfaces = null
        generation++
    }

    /** Frames that are still being drawn can use all of it, so the game frees it together with their other resources. */
    override fun close() {
        closeTerrain()
        tracer?.close()
        tracer = null
        device.createCommandEncoder().queueForDestroy {
            structures.close()
            memory.close()
        }
    }
}
