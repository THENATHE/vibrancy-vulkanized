package com.thenathe.vibrancyvulkanized.ambient

import com.mojang.renderpearl.api.textures.GpuTextureView
import com.thenathe.vibrancyvulkanized.GlobalIllumination
import com.thenathe.vibrancyvulkanized.VibrancySettings
import com.thenathe.vibrancyvulkanized.config.HardwareRayTracing
import com.thenathe.vibrancyvulkanized.render.LightFrame
import com.thenathe.vibrancyvulkanized.rt.LightSources
import com.thenathe.vibrancyvulkanized.rt.RayTracing
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component

/**
 * Global illumination with hardware ray tracing. The light on surfaces near the camera comes from rays through the real
 * terrain, see [com.thenathe.vibrancyvulkanized.rt.TracedSurfaces]. Everything else, which is what is further away, plants
 * and other shapes without straight sides, and all that isn't ready yet, keeps the light of the volume. Where rays can't be
 * used at all that is everything, so that it looks like "On".
 */
object TracedIllumination {
    /** What the terrain shader needs. */
    internal class Light(val texture: GpuTextureView, val table: Long)

    /** Null while the light of the volume has to do. */
    internal var light: Light? = null
        private set

    /** Whether the config screen shows [mode] as something that this device can't do. */
    fun isUnavailable(mode: GlobalIllumination) = mode == GlobalIllumination.RAY_TRACED && HardwareRayTracing.unavailableReason() != null

    /** For the player: why it looks like "On" at the moment. */
    fun notice(): Component? = when {
        HardwareRayTracing.unavailableReason() != null ->
            Component.translatable("config.vibrancy.globalIllumination.mode.no_ray_tracing", HardwareRayTracing.unavailableReason()!!)
        RayTracing.getNeedsRestart() -> Component.translatable("config.vibrancy.globalIllumination.mode.restart")
        VibrancySettings.globalIllumination == GlobalIllumination.RAY_TRACED && RayTracing.getFailure() != null ->
            Component.translatable("config.vibrancy.globalIllumination.mode.failed", RayTracing.getFailure()!!)
        else -> null
    }

    /** Outside of render passes, after the structure for rays was brought up to date. */
    internal fun update(frame: LightFrame, sources: LightSources, isVisible: (Long) -> Boolean) {
        val scene = RayTracing.getIlluminationScene()

        if (scene == null) {
            stop()
            return
        }

        try {
            scene.updateSurfaces(BlockPos(frame.camera.intX, frame.camera.intY, frame.camera.intZ), sources, isVisible) { tracer, isChanging ->
                EntityIllumination.update(frame, tracer, isChanging)
            }
            EntityIllumination.texture = scene.entityLight
            light = scene.surfaceLight?.let { Light(it, scene.surfaceTable) }
        } catch (problem: Throwable) {
            RayTracing.fail(problem)
            stop()
        }
    }

    fun stop() {
        light = null
        EntityIllumination.texture = null
    }
}
