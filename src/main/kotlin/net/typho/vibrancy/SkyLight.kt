package net.typho.vibrancy

import com.mojang.logging.LogUtils
import com.mojang.blaze3d.vertex.VertexFormat
import com.mojang.renderpearl.api.commands.RenderPass
import com.thenathe.vibrancyvulkanized.VibrancySettings
import com.thenathe.vibrancyvulkanized.render.BlockLightRenderer
import com.thenathe.vibrancyvulkanized.render.EntityGeometry
import com.thenathe.vibrancyvulkanized.render.LightFrame
import com.thenathe.vibrancyvulkanized.render.LightPipelines
import com.thenathe.vibrancyvulkanized.render.PushConstants
import com.thenathe.vibrancyvulkanized.render.QuadDraws
import com.thenathe.vibrancyvulkanized.render.SkyShadowMapProvider
import com.thenathe.vibrancyvulkanized.render.SkyShadowProvider
import com.thenathe.vibrancyvulkanized.render.VisibleTerrain
import com.thenathe.vibrancyvulkanized.surface.SurfaceShading
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.util.Mth
import net.minecraft.world.level.dimension.DimensionType
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Vector3f
import org.joml.Vector4f
import kotlin.math.PI
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/** Light from the sun, the moon or an End flash. */
object SkyLight {
    private val LOGGER = LogUtils.getLogger()

    /** Half the width of the shadow map in blocks. */
    private const val SHADOW_DISTANCE = 256f
    /** The sun's shadows move in steps this large, less than a pixel of a block 30 blocks away. */
    private const val ANGLE_STEP = 0.1f

    /** Next to the brightness of the game's own flash. Upstream's value. */
    private const val END_FLASH_BRIGHTNESS = 1.5f

    /** Set another provider to replace shadow maps, the old one has to be closed. */
    var shadows: SkyShadowProvider = SkyShadowMapProvider()
        set(value) {
            val reason = value.unavailableReason()

            if (reason != null) {
                LOGGER.warn("(Vibrancy) Keeping {}, {} is not available: {}", field.javaClass.simpleName, value.javaClass.simpleName, reason)
                return
            }

            field.close()
            field = value
        }

    // debug info
    var isRendered = false
        private set
    var lightDirection = Vector3f(0f, 0f, 1f)
        private set
    var lightColor = Vector3f(0f)
        private set

    private val skyMatrix = Matrix4f()

    /** The game's own End flash lights everything evenly, it is left out when this draws one with shadows. */
    @JvmStatic
    fun replacesEndFlash(level: ClientLevel) = VibrancySettings.enabled && VibrancySettings.hideEndFlash && VibrancySettings.skyLightEnabled && level.dimensionType().hasEndFlashes()

    /** Returns false if there is no light at the moment. */
    private fun updateLight(level: ClientLevel, partialTick: Float): Boolean {
        val minecraft = Minecraft.getInstance()
        val gameState = minecraft.gameRenderer.gameRenderState()

        skyMatrix.identity()

        if (level.dimensionType().hasEndFlashes()) {
            if (minecraft.options.hideLightningFlash().get()) {
                return false
            }

            val state = level.endFlashState() ?: return false
            var intensity = state.getIntensity(partialTick)

            if (minecraft.gui.hud.bossOverlay.shouldCreateWorldFog()) {
                intensity /= 3
            }

            skyMatrix.rotateX(Math.toRadians(state.xAngle.toDouble()).toFloat())
            skyMatrix.rotateY(Math.toRadians(state.yAngle.toDouble() + 180).toFloat())
            gameState.lightmapRenderState.skyLightColor.mul(END_FLASH_BRIGHTNESS * intensity, lightColor)
        } else {
            val info = SkyLightInfoLoader.registry[level.dimension().identifier()] ?: return false
            val skyRenderState = gameState.levelRenderState.skyRenderState

            if (skyRenderState.skybox != DimensionType.Skybox.OVERWORLD) {
                return false
            }

            val step = Math.toRadians(ANGLE_STEP.toDouble()).toFloat()
            val horizonAngle = Mth.positiveModulo((PI / 2).toFloat() + skyRenderState.sunAngle, 2 * PI.toFloat())
            val isDay = horizonAngle < PI.toFloat()
            val lightAngle = if (isDay) horizonAngle else horizonAngle - PI.toFloat()

            skyMatrix.rotateX(-round(lightAngle / step) * step)
            skyMatrix.rotateY(Math.toRadians(90.0).toFloat())

            if (isDay) {
                val sunriseColor = skyRenderState.sunriseAndSunsetColor
                info.sunColor.lerp(Vector3f(sunriseColor.x(), sunriseColor.y(), sunriseColor.z()), sunriseColor.w().coerceIn(0f, 1f), lightColor)
            } else {
                info.moonColor.mul(DimensionType.MOON_BRIGHTNESS_PER_PHASE[skyRenderState.moonPhase.index()], lightColor)
            }

            lightColor.mul(sqrt(sin(lightAngle).coerceAtLeast(0f)))
            lightColor.mul((1 - level.getRainLevel(partialTick) * 0.75f - level.getThunderLevel(partialTick) * 0.75f).coerceIn(0f, 1f))
            lightColor.mul(info.brightness)
        }

        lightColor.mul(VibrancySettings.skyLightBrightness)

        // the matrix turns the world so that the light comes from -Z, this is the way back
        lightDirection = Vector4f(0f, 0f, -1f, 0f)
            .mul(skyMatrix.invert(Matrix4f()))
            .xyz(Vector3f())
        skyMatrix.scale(1f / SHADOW_DISTANCE)

        return lightColor.x + lightColor.y + lightColor.z > 1e-3f
    }

    /** Frees the shadow maps, until the next [prepare] that has light. */
    fun stop() {
        isRendered = false
        shadows.close()
    }

    /** For everything that happens outside of render passes. */
    fun prepare(frame: LightFrame) {
        if (!VibrancySettings.skyLightEnabled) {
            stop()
            return
        }

        val level = Minecraft.getInstance().level
        isRendered = level != null && updateLight(level, frame.partialTick)

        if (isRendered) {
            shadows.update(skyMatrix, frame)
        }
    }

    fun render(pass: RenderPass, frame: LightFrame, translucent: Boolean) {
        if (!isRendered && !SurfaceShading.hasSkySheen()) {
            return
        }

        val pipeline = if (isRendered) LightPipelines.skyLight(shadows, null, translucent) else LightPipelines.skySheen(translucent)

        if (!LightPipelines.use(pass, pipeline)) {
            return
        }

        BlockLightRenderer.bindTerrainTextures(pass)

        val flags = if (isRendered) shadows.bind(pass) else 0

        VisibleTerrain.draw(pass, pipeline, translucent) { region ->
            PushConstants.begin()
                .mat4(shadows.shadowMatrix)
                .vec4(
                    (region.originX - frame.camera.intX).toFloat(),
                    (region.originY - frame.camera.intY).toFloat(),
                    (region.originZ - frame.camera.intZ).toFloat(),
                    flags.toFloat()
                )
                .vec4(lightDirection.x, lightDirection.y, lightDirection.z, frame.ageOf(region))
                .vec4(lightColor.x, lightColor.y, lightColor.z, region.id.toFloat())
                .push(pass)
        }
    }

    fun renderEntities(pass: RenderPass, frame: LightFrame, translucent: Boolean) {
        if (!isRendered || !VibrancySettings.skyLightOnEntities) {
            return
        }

        val camera = Vec3(frame.camera.x, frame.camera.y, frame.camera.z)
        val flags = shadows.bind(pass)

        var format: VertexFormat? = null
        var isUsable = false

        for (batch in EntityGeometry.getBatches()) {
            if (batch.key.isTranslucent != translucent || !batch.hasLightLevel()) {
                continue
            }

            if (batch.key.format !== format) {
                format = batch.key.format
                isUsable = EntityGeometry.usePipeline(pass, LightPipelines.skyLight(shadows, format, translucent))
            }

            if (!isUsable) {
                continue
            }

            batch.bindTexture(pass)

            // most are close enough to get all of the light and can be drawn together
            for (part in 0 until batch.size()) {
                val entity = batch.entry(part)

                if (entity.isVisible && entityStrength(entity, camera) == 1f) {
                    batch.collect(part)
                }
            }

            if (!QuadDraws.isEmpty()) {
                pushEntityConstants(pass, flags, 1f)
                QuadDraws.draw(pass)
            }

            for (part in 0 until batch.size()) {
                val entity = batch.entry(part)
                val strength = entityStrength(entity, camera)

                if (entity.isVisible && strength > 0f && strength < 1f) {
                    batch.collect(part)
                    pushEntityConstants(pass, flags, strength)
                    QuadDraws.draw(pass)
                }
            }
        }
    }

    private fun pushEntityConstants(pass: RenderPass, flags: Int, strength: Float) {
        PushConstants.begin()
            .mat4(shadows.shadowMatrix)
            .vec4(0f, 0f, 0f, flags.toFloat())
            .vec4(lightDirection.x, lightDirection.y, lightDirection.z, 0f)
            .vec4(lightColor.x * strength, lightColor.y * strength, lightColor.z * strength, 0f)
            .push(pass)
    }

    /** Entities further away than their shadows reach are not lit, so the light on them fades out before that. */
    private fun entityStrength(entity: EntityGeometry.Entry, camera: Vec3): Float {
        val distance = sqrt(entity.bounds.distanceToSqr(camera)).toFloat()
        val end = VibrancySettings.skyLightEntityShadowDistance.toFloat()
        return ((end - distance) / (end * 0.25f)).coerceIn(0f, 1f)
    }
}
