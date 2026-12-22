package com.thenathe.vibrancyvulkanized.rt

import com.mojang.logging.LogUtils
import com.thenathe.vibrancyvulkanized.GlobalIllumination
import com.thenathe.vibrancyvulkanized.VibrancySettings
import com.thenathe.vibrancyvulkanized.ambient.AmbientTerrain
import com.thenathe.vibrancyvulkanized.render.LightFrame
import com.thenathe.vibrancyvulkanized.render.LightShadowProvider
import com.thenathe.vibrancyvulkanized.render.ShadowMapProvider
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.typho.vibrancy.storage.RaytracedLight

/**
 * The switch for ray traced shadows and ray traced global illumination, which share a [TracedScene]. All of it has to be
 * called on the render thread. While they are turned off, not possible on this device or failed, [provider] and
 * [illuminationScene] are null, and shadow maps and the light volume do the work.
 */
object RayTracing {
    private val LOGGER = LogUtils.getLogger()

    private var scene: TracedScene? = null
    private var active: RayQueryProvider? = null
    private var hasReportedUnavailable = false
    private var wantedShadows = false
    private var wantedIllumination = false

    /**
     * Why ray tracing was given up although the device supports it, or null. Turning [VibrancySettings.hardwareRayTracing]
     * or ray traced [VibrancySettings.globalIllumination] off and on again gives it another try.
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

    /** Whether lights get their shadows from rays. */
    @JvmStatic
    val isActive: Boolean
        get() = active != null

    /** The scene if it has what global illumination needs. */
    internal val illuminationScene: TracedScene?
        get() = scene?.takeIf { it.hasSurfaces }

    fun init() {
        ClientChunkEvents.CHUNK_LOAD.register { _, chunk -> scene?.chunkLoaded(chunk.pos.x, chunk.pos.z) }
    }

    /** Follows the settings. Null when shadow maps should be used. [maps] can answer for a ray where they leave no doubt. */
    fun provider(maps: ShadowMapProvider): LightShadowProvider? {
        val wantsShadows = VibrancySettings.hardwareRayTracing
        val wantsIllumination = VibrancySettings.globalIllumination == GlobalIllumination.RAY_TRACED && !AmbientTerrain.isUnavailable()

        if ((wantsShadows && !wantedShadows) || (wantsIllumination && !wantedIllumination)) {
            failure = null
            hasReportedUnavailable = false
        }

        wantedShadows = wantsShadows
        wantedIllumination = wantsIllumination

        if (!wantsShadows && !wantsIllumination) {
            failure = null
            close()
        } else if (failure == null) {
            start(maps, wantsShadows, wantsIllumination)
        }

        return active
    }

    private fun start(maps: ShadowMapProvider, wantsShadows: Boolean, wantsIllumination: Boolean) {
        if (scene?.hasSurfaces == wantsIllumination && (active != null) == wantsShadows) {
            return
        }

        val reason = unavailableReason()

        if (reason != null) {
            if (!hasReportedUnavailable) {
                LOGGER.info("(Vibrancy) Ray tracing is turned on but not available, using {}: {}", describeFallback(), reason)
                hasReportedUnavailable = true
            }

            return
        }

        try {
            if (scene?.hasSurfaces != wantsIllumination) {
                close()
                scene = TracedScene(RayTracingSupport.device(), wantsIllumination)
                LOGGER.info("(Vibrancy) Ray tracing on {}", RayTracingSupport.describeDevice())
            }

            active?.close()
            active = if (wantsShadows) RayQueryProvider(scene!!, maps) else null
        } catch (problem: Throwable) {
            fail(problem)
        }
    }

    private fun describeFallback() = listOfNotNull(
        "shadow maps".takeIf { wantedShadows },
        "global illumination without it".takeIf { wantedIllumination }
    ).joinToString(" and ")

    /** Prepares the frame, and goes back to shadow maps if that fails. [lights] can be anything if only global illumination is on. */
    fun update(lights: List<RaytracedLight>, visible: List<RaytracedLight>, frame: LightFrame) {
        try {
            val provider = active

            if (provider != null) {
                provider.update(lights, visible, frame)
            } else {
                scene?.update(listOf(), frame)
            }
        } catch (problem: Throwable) {
            fail(problem)
        }
    }

    fun fail(problem: Throwable) {
        if (problem is VirtualMachineError) {
            throw problem
        }

        failure = problem.message ?: problem.javaClass.simpleName
        LOGGER.error("(Vibrancy) Ray tracing stopped working, using {} from now on", describeFallback(), problem)

        // whatever broke can also be in the way of cleaning up, which must not take the game down
        try {
            close()
        } catch (second: Throwable) {
            LOGGER.warn("(Vibrancy) Ray tracing could not be cleaned up, its memory stays in use until the game is closed", second)
        }
    }

    @JvmStatic
    fun blockChanged(pos: BlockPos) {
        scene?.blockChanged(pos)
    }

    /** Called whenever something in a section looks different, which includes its light. */
    fun sectionChanged(x: Int, y: Int, z: Int) {
        scene?.lightChanged(SectionPos.asLong(x, y, z))
    }

    @JvmStatic
    val isSettled: Boolean
        get() = scene?.isSettled == true

    /** Numbers for the debug screen and for tests. */
    @JvmStatic
    fun describe() = scene?.describe() ?: "off"

    fun close() {
        val provider = active
        val oldScene = scene
        active = null
        scene = null
        provider?.close()
        oldScene?.close()
    }
}
