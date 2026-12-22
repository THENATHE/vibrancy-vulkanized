package com.thenathe.vibrancyvulkanized.rt

import com.mojang.logging.LogUtils
import com.thenathe.vibrancyvulkanized.VibrancySettings
import com.thenathe.vibrancyvulkanized.render.LightFrame
import com.thenathe.vibrancyvulkanized.render.LightShadowProvider
import com.thenathe.vibrancyvulkanized.render.ShadowMapProvider
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents
import net.minecraft.core.BlockPos
import net.typho.vibrancy.storage.RaytracedLight

/**
 * The switch for ray traced shadows. All of it has to be called on the render thread. While they are turned off, not
 * possible on this device or failed, [provider] is null and shadow maps do the work.
 */
object RayTracing {
    private val LOGGER = LogUtils.getLogger()

    private var active: RayQueryProvider? = null
    private var hasReportedUnavailable = false

    /**
     * Why ray tracing was given up although the device supports it, or null. Turning [VibrancySettings.hardwareRayTracing]
     * off and on again gives it another try.
     */
    @JvmStatic
    var failure: String? = null
        private set

    /** Whether it can be used until the game is closed, no matter if it is turned on. */
    @JvmStatic
    fun isAvailable() = RayTracingSupport.isAvailable()

    /** For the player, such as "the game is running on OpenGL, not Vulkan". Null if it is available. */
    @JvmStatic
    fun unavailableReason(): String? = RayTracingSupport.unavailableReason()

    /** Whether the device can do it, but only after a restart because the game was started with it turned off. */
    @JvmStatic
    val needsRestart: Boolean
        get() = RayTracingSupport.needsRestart()

    @JvmStatic
    val isActive: Boolean
        get() = active != null

    fun init() {
        ClientChunkEvents.CHUNK_LOAD.register { _, chunk -> active?.chunkLoaded(chunk.pos.x, chunk.pos.z) }
    }

    /** Follows the setting. Null when shadow maps should be used. [maps] can answer for a ray where they leave no doubt. */
    fun provider(maps: ShadowMapProvider): LightShadowProvider? {
        if (!VibrancySettings.hardwareRayTracing) {
            failure = null
            hasReportedUnavailable = false
            close()
        } else if (active == null && failure == null) {
            start(maps)
        }

        return active
    }

    private fun start(maps: ShadowMapProvider) {
        val reason = unavailableReason()

        if (reason != null) {
            if (!hasReportedUnavailable) {
                LOGGER.info("(Vibrancy) Ray tracing is turned on but not available, using shadow maps: {}", reason)
                hasReportedUnavailable = true
            }

            return
        }

        try {
            active = RayQueryProvider(RayTracingSupport.device(), maps)
            LOGGER.info("(Vibrancy) Ray tracing on {}", RayTracingSupport.describeDevice())
        } catch (problem: Throwable) {
            fail(problem)
        }
    }

    /** Prepares the frame, and goes back to shadow maps if that fails. */
    fun update(lights: List<RaytracedLight>, visible: List<RaytracedLight>, frame: LightFrame) {
        try {
            active?.update(lights, visible, frame)
        } catch (problem: Throwable) {
            fail(problem)
        }
    }

    fun fail(problem: Throwable) {
        if (problem is VirtualMachineError) {
            throw problem
        }

        failure = problem.message ?: problem.javaClass.simpleName
        LOGGER.error("(Vibrancy) Ray tracing stopped working, using shadow maps from now on", problem)

        // whatever broke can also be in the way of cleaning up, which must not take the game down
        try {
            close()
        } catch (second: Throwable) {
            LOGGER.warn("(Vibrancy) Ray tracing could not be cleaned up, its memory stays in use until the game is closed", second)
        }
    }

    @JvmStatic
    fun blockChanged(pos: BlockPos) {
        active?.blockChanged(pos)
    }

    @JvmStatic
    val isSettled: Boolean
        get() = active?.isSettled == true

    /** Numbers for the debug screen and for tests. */
    @JvmStatic
    fun describe() = active?.describe() ?: "off"

    fun close() {
        val provider = active
        active = null
        provider?.close()
    }
}
