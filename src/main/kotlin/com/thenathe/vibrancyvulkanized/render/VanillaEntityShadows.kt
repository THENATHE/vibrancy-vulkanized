package com.thenathe.vibrancyvulkanized.render

import com.thenathe.vibrancyvulkanized.VibrancySettings
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.world.phys.Vec3
import net.typho.vibrancy.SkyLight
import net.typho.vibrancy.storage.RaytracedLight
import kotlin.math.sqrt

/**
 * The round shadows the game draws under entities. They go where a light casts a real one, and stay everywhere else, as an
 * entity without any looks like it floats.
 */
object VanillaEntityShadows {
    /** To be called between the game extracting [state] and drawing it. */
    fun update(state: EntityRenderState, camera: Vec3) {
        if (!VibrancySettings.hideVanillaEntityShadows || state.shadowPieces.isEmpty()) {
            return
        }

        val remaining = 1 - realShadowStrength(state, camera)

        if (remaining <= 0) {
            state.shadowPieces.clear()
        } else if (remaining < 1) {
            state.shadowPieces.replaceAll {
                EntityRenderState.ShadowPiece(it.relativeX(), it.relativeY(), it.relativeZ(), it.shapeBelow(), it.alpha() * remaining)
            }
        }
    }

    private fun realShadowStrength(state: EntityRenderState, camera: Vec3): Float {
        val skyLevel = (state.lightCoords shr 20) and 0xF
        val isInSkyShadowRange = camera.distanceToSqr(state.x, state.y, state.z) < VibrancySettings.skyLightEntityShadowDistance * VibrancySettings.skyLightEntityShadowDistance

        if (SkyLight.isRendered() && isInSkyShadowRange && skyLevel > 0) {
            val color = SkyLight.getLightColor()
            val strength = skyLevel / 4f * maxOf(color.x, color.y, color.z) * 10

            if (strength >= 1) {
                return 1f
            }
        }

        val range = VibrancySettings.entityShadowDistance.toDouble()
        return BlockLightRenderer.visible.maxOfOrNull {
            if (it.distanceSquared > range * range) 0f else strengthOf(it, state)
        } ?: 0f
    }

    /** Reaches 1 well inside of the light, which keeps the game's shadow from appearing at once on the way out. */
    private fun strengthOf(light: RaytracedLight, state: EntityRenderState): Float {
        val distance = sqrt(Vec3(light.x, light.y, light.z).distanceToSqr(state.x, state.y, state.z)).toFloat()
        return ((1 - distance / light.info.radius) * 4).coerceIn(0f, 1f)
    }
}
