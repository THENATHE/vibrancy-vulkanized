package com.thenathe.vibrancyvulkanized.rt

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.BindGroupLayout
import com.mojang.renderpearl.api.pipeline.UniformType
import com.mojang.renderpearl.api.textures.FilterMode
import com.thenathe.vibrancyvulkanized.VibrancySettings
import com.thenathe.vibrancyvulkanized.render.LightFrame
import com.thenathe.vibrancyvulkanized.render.LightShadowProvider
import com.thenathe.vibrancyvulkanized.render.PushConstants
import com.thenathe.vibrancyvulkanized.render.ShadowMapProvider
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.typho.vibrancy.Vibrancy
import net.typho.vibrancy.storage.RaytracedLight
import java.util.IdentityHashMap

/**
 * Terrain shadows from one ray per pixel and light, through the structure in [scene].
 *
 * The game can't bind acceleration structures or storage buffers, so the shader gets their addresses as push constants.
 */
internal class RayQueryProvider(private val scene: TracedScene, private val maps: ShadowMapProvider) : LightShadowProvider {
    companion object {
        // same as in ray_query_term.glsl
        private const val FLAG_ONLY_EDGES = 8
    }

    private var lightTable: DeviceMemory.Buffer? = null
    private val lightAddresses = IdentityHashMap<RaytracedLight, Long>()
    private var generation = scene.generation

    override fun getShaderDefine() = "RAY_QUERY"

    override fun getFragmentShader() = "raytraced_light/render_ray_query"

    private val bindGroupLayout: BindGroupLayout = BindGroupLayout.builder()
        .withUniform("u_TransmissionTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .withUniform("u_ShadowTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .withUniform("u_TranslucentDepthTex", UniformType.COMBINED_IMAGE_SAMPLER)
        .build()

    override fun getBindGroupLayout() = bindGroupLayout

    override fun hasShadowData() = true

    override fun unavailableReason() = RayTracing.unavailableReason()

    override fun update(lights: List<RaytracedLight>, visible: List<RaytracedLight>, frame: LightFrame) {
        val haveChanged = scene.update(lights, frame)

        if (scene.generation != generation) {
            generation = scene.generation
            lightAddresses.clear()
        }

        if (haveChanged) {
            uploadLights(scene.terrain?.chosenLights ?: listOf(), scene.origin)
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

        val table = scene.memory.upload(lights.size.toLong() * LightRecord.BYTES, DeviceMemory.STORAGE)
        lightTable = table

        lights.forEachIndexed { index, light ->
            val offset = index.toLong() * LightRecord.BYTES
            LightRecord.write(
                table.mapped + offset,
                (light.x - origin.x).toFloat(),
                (light.y - origin.y).toFloat(),
                (light.z - origin.z).toFloat(),
                scene.structures.sectionTableAddress()
            )
            lightAddresses[light] = table.address + offset
        }
    }

    override fun isReady(light: RaytracedLight) = scene.terrain?.isReady(light) == true && light in lightAddresses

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
        constants.longs(scene.structures.sceneAddress(), lightAddresses.getValue(light))
    }

    /** Sections keep track of their own changes. */
    override fun invalidate(light: RaytracedLight) {
    }

    override fun release(light: RaytracedLight) {
    }

    /** The structure stays, global illumination may still need it. */
    override fun close() {
        lightAddresses.clear()
        lightTable?.release()
        lightTable = null
    }
}
