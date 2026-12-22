package com.thenathe.vibrancyvulkanized.render

import com.thenathe.vibrancyvulkanized.VanillaLightMode
import com.thenathe.vibrancyvulkanized.VibrancySettings
import net.caffeinemc.mods.sodium.client.model.light.data.LightDataAccess
import net.caffeinemc.mods.sodium.client.model.light.data.QuadLightData
import net.caffeinemc.mods.sodium.client.model.quad.ModelQuadView
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.typho.vibrancy.ext.LightDataCacheExt
import kotlin.math.max

/**
 * Draws the game's own light smoother, by changing the light stored in the vertices of terrain while they are built. That
 * costs nothing per frame and doesn't depend on how or with what they are drawn.
 */
object VanillaLight {
    // flags of ModelQuadFlags
    private const val IS_PARALLEL = 2
    private const val IS_ALIGNED = 4

    /** What terrain is built with, read by chunk builder threads. */
    @JvmStatic
    @Volatile
    var isSmooth = false
        private set

    /** Terrain has to be built again when the mode changes. */
    fun tick(minecraft: Minecraft) {
        val wanted = VibrancySettings.enabled && VibrancySettings.vanillaLight == VanillaLightMode.SMOOTH

        if (wanted != isSmooth) {
            isSmooth = wanted

            if (minecraft.level != null) {
                minecraft.levelExtractor.allChanged()
            }
        }
    }

    /** Replaces the light Sodium found for a quad, but not its ambient occlusion. */
    @JvmStatic
    fun smooth(cache: LightDataAccess, quad: ModelQuadView, pos: BlockPos, lightFace: Direction, out: QuadLightData) {
        val light = smoothedLight(cache) ?: return
        val own = cache.get(pos)

        if (LightDataAccess.unpackEM(own)) {
            return
        }

        // faces take their light from the block in front of them, everything else from the block it is in
        val hasFront = quad.`sodium$getFlags`() and (IS_PARALLEL or IS_ALIGNED) != 0
        val frontX = if (hasFront) lightFace.stepX else 0
        val frontY = if (hasFront) lightFace.stepY else 0
        val frontZ = if (hasFront) lightFace.stepZ else 0
        val isFrontOpen = light.isOpen(pos.x + frontX, pos.y + frontY, pos.z + frontZ)

        if (!isFrontOpen && !light.isOpen(pos.x, pos.y, pos.z)) {
            return
        }

        val seedX = if (isFrontOpen) pos.x + frontX else pos.x
        val seedY = if (isFrontOpen) pos.y + frontY else pos.y
        val seedZ = if (isFrontOpen) pos.z + frontZ else pos.z

        for (i in 0 until 4) {
            out.lm[i] = withLuminance(
                light.sample(
                    seedX,
                    seedY,
                    seedZ,
                    pos.x + quad.`sodium$getX`(i).coerceIn(0f, 1f) + frontX * 0.5f,
                    pos.y + quad.`sodium$getY`(i).coerceIn(0f, 1f) + frontY * 0.5f,
                    pos.z + quad.`sodium$getZ`(i).coerceIn(0f, 1f) + frontZ * 0.5f
                ),
                own
            )
        }
    }

    /** Fluids use the brighter one of their own block and the one above on every side. */
    @JvmStatic
    fun smoothFluid(cache: LightDataAccess, quad: ModelQuadView, pos: BlockPos, out: QuadLightData) {
        val light = smoothedLight(cache) ?: return
        val own = cache.get(pos)
        val isAboveOpen = light.isOpen(pos.x, pos.y + 1, pos.z)

        if (LightDataAccess.unpackEM(own) || LightDataAccess.unpackEM(cache.get(pos.x, pos.y + 1, pos.z)) || !light.isOpen(pos.x, pos.y, pos.z)) {
            return
        }

        for (i in 0 until 4) {
            val x = pos.x + quad.`sodium$getX`(i).coerceIn(0f, 1f)
            val z = pos.z + quad.`sodium$getZ`(i).coerceIn(0f, 1f)
            val inside = light.sample(pos.x, pos.y, pos.z, x, pos.y + 0.5f, z)
            val above = if (isAboveOpen) light.sample(pos.x, pos.y + 1, pos.z, x, pos.y + 1.5f, z) else inside

            out.lm[i] = withLuminance(
                (max(SmoothedLight.skyLight(inside), SmoothedLight.skyLight(above)) shl 16) or
                    max(SmoothedLight.blockLight(inside), SmoothedLight.blockLight(above)),
                own
            )
        }
    }

    private fun smoothedLight(cache: LightDataAccess) = if (isSmooth) (cache as? LightDataCacheExt)?.`vibrancy$smoothedLight`() else null

    private fun withLuminance(light: Int, word: Int) =
        (SmoothedLight.skyLight(light) shl 16) or max(SmoothedLight.blockLight(light), LightDataAccess.unpackLU(word) * 16)
}
