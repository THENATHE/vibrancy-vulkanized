package com.thenathe.vibrancyvulkanized.rt

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.BindGroupLayout
import com.mojang.renderpearl.api.pipeline.UniformType
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.backend.vulkan.VulkanDevice
import com.thenathe.vibrancyvulkanized.VibrancySettings
import com.thenathe.vibrancyvulkanized.render.LightFrame
import com.thenathe.vibrancyvulkanized.render.LightShadowProvider
import com.thenathe.vibrancyvulkanized.render.PushConstants
import com.thenathe.vibrancyvulkanized.render.ShadowMapProvider
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.typho.vibrancy.Vibrancy
import net.typho.vibrancy.storage.RaytracedLight
import org.lwjgl.vulkan.VK12
import java.util.IdentityHashMap

/**
 * Terrain shadows from one ray per pixel and light. The structure the rays go through covers the nearest lights, whether
 * they are on screen or not, so that turning around doesn't change it.
 *
 * The game can't bind acceleration structures or storage buffers, so the shader gets their addresses as push constants.
 */
internal class RayQueryProvider(private val device: VulkanDevice, private val maps: ShadowMapProvider) : LightShadowProvider {
    companion object {
        /** How far the camera can get from the origin, in blocks, before everything is placed again. Keeps floats precise. */
        private const val MAX_ORIGIN_DISTANCE = 64
        // same as in ray_query_term.glsl
        private const val FLAG_ONLY_EDGES = 8
    }

    private val memory = DeviceMemory(device)
    private val structures = AccelerationStructures(device, memory)
    private var terrain: TracedTerrain? = null
    private var origin: BlockPos? = null

    private var lightTable: DeviceMemory.Buffer? = null
    private val lightAddresses = IdentityHashMap<RaytracedLight, Long>()

    override val shaderDefine = "RAY_QUERY"

    override val fragmentShader = "raytraced_light/render_ray_query"

    override val bindGroupLayout: BindGroupLayout = BindGroupLayout.builder()
        .withUniform("u_TransmissionTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .withUniform("u_ShadowTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .withUniform("u_TranslucentDepthTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .build()

    override val hasShadowData = true

    override fun unavailableReason() = RayTracing.unavailableReason()

    override fun update(lights: List<RaytracedLight>, visible: List<RaytracedLight>, frame: LightFrame) {
        val client = Minecraft.getInstance()
        val level = client.level ?: return

        if (terrain?.isOutdated(client) == true) {
            closeTerrain()
        }

        val terrain = terrain ?: TracedTerrain(client, level, structures).also { terrain = it }
        var lightsChanged = terrain.select(lights)

        val cameraSection = SectionPos.of(BlockPos.containing(frame.camera.x, frame.camera.y, frame.camera.z)).origin()
        val origin = origin?.takeIf { it.distManhattan(cameraSection) <= MAX_ORIGIN_DISTANCE } ?: cameraSection.also {
            origin = it
            terrain.originChanged()
            lightsChanged = true
        }

        val hasWork = terrain.update()

        if (hasWork) {
            val encoder = device.createCommandEncoder()
            val commands = encoder.allocateAndBeginTransientCommandBuffer()
            terrain.record(commands, origin)
            DeviceMemory.check(VK12.vkEndCommandBuffer(commands), "end the ray tracing commands")
            encoder.execute(commands)
        }

        if (hasWork || lightsChanged) {
            terrain.updateReadiness()
            uploadLights(terrain.chosenLights, origin)
        }
    }

    /** The `TracedLight` structs of ray_query_term.glsl. */
    private fun uploadLights(lights: List<RaytracedLight>, origin: BlockPos) {
        lightTable?.release()
        lightTable = null
        lightAddresses.clear()

        if (lights.isEmpty()) {
            return
        }

        val table = memory.upload(lights.size.toLong() * LightRecord.BYTES, DeviceMemory.STORAGE)
        lightTable = table

        lights.forEachIndexed { index, light ->
            val offset = index.toLong() * LightRecord.BYTES
            LightRecord.write(
                table.mapped + offset,
                (light.x - origin.x).toFloat(),
                (light.y - origin.y).toFloat(),
                (light.z - origin.z).toFloat(),
                structures.sectionTableAddress()
            )
            lightAddresses[light] = table.address + offset
        }
    }

    override fun isReady(light: RaytracedLight) = terrain?.isReady(light) == true && light in lightAddresses

    override fun bind(pass: RenderPass, light: RaytracedLight): Int {
        pass.setUniform(
            "u_TransmissionTex",
            Minecraft.getInstance().textureManager.getTexture(Vibrancy.transmissionAtlasLocation).textureView(),
            RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
        )

        val flags = maps.bindDepths(pass, light)
        // a map that is waiting to be redrawn could be wrong about what changed
        return if (VibrancySettings.raysOnlyAtShadowEdges && !maps.isDirty(light)) flags or FLAG_ONLY_EDGES else flags
    }

    override fun writeShadowData(constants: PushConstants, light: RaytracedLight) {
        constants.longs(structures.sceneAddress(), lightAddresses.getValue(light))
    }

    /** Sections keep track of their own changes. */
    override fun invalidate(light: RaytracedLight) {
    }

    override fun release(light: RaytracedLight) {
    }

    fun blockChanged(pos: BlockPos) {
        terrain?.blockChanged(pos)
    }

    fun chunkLoaded(chunkX: Int, chunkZ: Int) {
        terrain?.chunkLoaded(chunkX, chunkZ)
    }

    val isSettled: Boolean
        get() = terrain?.isSettled == true

    fun describe() = "${terrain?.describe() ?: "no terrain"} total=${memory.liveBytes() / 1024} KB"

    private fun closeTerrain() {
        terrain?.close()
        terrain = null
        // the scene still has the old sections in it until it is built again, and nothing may trace against that
        lightAddresses.clear()
    }

    /** Frames that are still being drawn can use all of it, so the game frees it together with their other resources. */
    override fun close() {
        closeTerrain()
        device.createCommandEncoder().queueForDestroy {
            structures.close()
            memory.close()
        }
    }
}
