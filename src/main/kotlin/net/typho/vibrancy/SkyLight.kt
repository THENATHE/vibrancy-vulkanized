package net.typho.vibrancy

import com.mojang.logging.LogUtils
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.IndexType
import com.thenathe.vibrancyvulkanized.VibrancySettings
import com.thenathe.vibrancyvulkanized.render.BlockLightRenderer
import com.thenathe.vibrancyvulkanized.render.LightFrame
import com.thenathe.vibrancyvulkanized.render.LightPipelines
import com.thenathe.vibrancyvulkanized.render.PushConstants
import com.thenathe.vibrancyvulkanized.render.SkyShadowMapProvider
import com.thenathe.vibrancyvulkanized.render.SkyShadowProvider
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.util.Mth
import net.minecraft.world.level.dimension.DimensionType
import net.typho.vibrancy.mixin.collection.DefaultChunkRendererAccessor
import net.typho.vibrancy.mixin.render.RenderSectionManagerAccessor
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
            gameState.lightmapRenderState.skyLightColor.mul(1.5f * intensity, lightColor) // TODO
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

    /** For everything that happens outside of render passes. */
    fun prepare(frame: LightFrame) {
        val level = Minecraft.getInstance().level
        isRendered = VibrancySettings.skyLightEnabled && level != null && updateLight(level, frame.partialTick)

        if (isRendered) {
            shadows.update(skyMatrix, frame)
        }
    }

    fun render(pass: RenderPass, frame: LightFrame) {
        val sectionManager = Vibrancy.sectionManager as RenderSectionManagerAccessor?

        if (!isRendered || sectionManager == null) {
            return
        }

        val chunkRenderer = sectionManager.`vibrancy$chunkRenderer`() as? DefaultChunkRendererAccessor ?: return
        val indices = chunkRenderer.`vibrancy$sharedIndexBuffer`().bufferObject ?: return
        val pipeline = LightPipelines.skyLight(shadows)

        if (!LightPipelines.use(pass, pipeline)) {
            return
        }

        BlockLightRenderer.bindTerrainTextures(pass)
        pass.setIndexBuffer(indices, IndexType.INT)

        val flags = shadows.bind(pass)
        val drawContext = chunkRenderer.`vibrancy$drawContext`()
        drawContext.setContext(pass, pipeline)

        // everything the camera sees is lit, which are the draws Sodium already has for this frame
        for (renderList in Vibrancy.sectionManager!!.renderLists.iterator(false)) {
            val region = renderList.region
            val resources = region.resources ?: continue
            var isBound = false

            for (terrainPass in Vibrancy.solidPasses) {
                if (region.getStorage(terrainPass) == null) {
                    continue
                }

                val batch = region.getCachedBatch(terrainPass)

                if (batch.isEmpty) {
                    continue
                }

                if (!isBound) {
                    PushConstants.begin()
                        .mat4(shadows.shadowMatrix)
                        .vec4(
                            (region.originX - frame.camera.intX).toFloat(),
                            (region.originY - frame.camera.intY).toFloat(),
                            (region.originZ - frame.camera.intZ).toFloat(),
                            flags.toFloat()
                        )
                        .vec4(lightDirection.x, lightDirection.y, lightDirection.z, 0f)
                        .vec4(lightColor.x, lightColor.y, lightColor.z, 0f)
                        .push(pass)
                    pass.setVertexBuffer(0, resources.geometryBuffer.slice())
                    isBound = true
                }

                batch.draw(drawContext)
                Vibrancy.drawCallsThisFrame++
            }
        }

        drawContext.endDraw()
    }
}
