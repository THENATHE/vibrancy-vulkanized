package net.typho.vibrancy;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.render.BlockLightRenderer;
import com.thenathe.vibrancyvulkanized.render.EntityBatch;
import com.thenathe.vibrancyvulkanized.render.EntityGeometry;
import com.thenathe.vibrancyvulkanized.render.LightFrame;
import com.thenathe.vibrancyvulkanized.render.LightPipelines;
import com.thenathe.vibrancyvulkanized.render.PushConstants;
import com.thenathe.vibrancyvulkanized.render.QuadDraws;
import com.thenathe.vibrancyvulkanized.render.SkyShadowMapProvider;
import com.thenathe.vibrancyvulkanized.render.SkyShadowProvider;
import com.thenathe.vibrancyvulkanized.render.VisibleTerrainKt;
import com.thenathe.vibrancyvulkanized.surface.SurfaceShading;
import kotlin.Unit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.slf4j.Logger;

/** Light from the sun, the moon or an End flash. */
public final class SkyLight {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final float PI = (float) Math.PI;

    /** Half the width of the shadow map in blocks. */
    private static final float SHADOW_DISTANCE = 256f;
    /** The sun's shadows move in steps this large, less than a pixel of a block 30 blocks away. */
    private static final float ANGLE_STEP = 0.1f;

    /** Next to the brightness of the game's own flash. Upstream's value. */
    private static final float END_FLASH_BRIGHTNESS = 1.5f;

    private static SkyShadowProvider shadows = new SkyShadowMapProvider();

    private static boolean isRendered;
    private static Vector3f lightDirection = new Vector3f(0f, 0f, 1f);
    private static final Vector3f lightColor = new Vector3f(0f);

    private static final Matrix4f skyMatrix = new Matrix4f();

    private SkyLight() {
    }

    public static SkyShadowProvider getShadows() {
        return shadows;
    }

    /** Replaces shadow maps with another provider, the old one is closed. Keeps what it has if the new one doesn't work here. */
    public static void setShadows(SkyShadowProvider provider) {
        String reason = provider.unavailableReason();

        if (reason != null) {
            LOGGER.warn("(Vibrancy) Keeping {}, {} is not available: {}", shadows.getClass().getSimpleName(), provider.getClass().getSimpleName(), reason);
            return;
        }

        shadows.close();
        shadows = provider;
    }

    public static boolean isRendered() {
        return isRendered;
    }

    public static Vector3f getLightDirection() {
        return lightDirection;
    }

    public static Vector3f getLightColor() {
        return lightColor;
    }

    /** The game's own End flash lights everything evenly, it is left out when this draws one with shadows. */
    public static boolean replacesEndFlash(ClientLevel level) {
        return VibrancySettings.enabled && VibrancySettings.hideEndFlash && VibrancySettings.skyLightEnabled && level.dimensionType().hasEndFlashes();
    }

    /** Returns false if there is no light at the moment. */
    private static boolean updateLight(ClientLevel level, float partialTick) {
        skyMatrix.identity();

        if (!(level.dimensionType().hasEndFlashes() ? updateEndFlash(level, partialTick) : updateSunOrMoon(level, partialTick))) {
            return false;
        }

        lightColor.mul(VibrancySettings.skyLightBrightness);

        // the matrix turns the world so that the light comes from -Z, this is the way back
        lightDirection = new Vector4f(0f, 0f, -1f, 0f)
                .mul(skyMatrix.invert(new Matrix4f()))
                .xyz(new Vector3f());
        skyMatrix.scale(1f / SHADOW_DISTANCE);

        return lightColor.x + lightColor.y + lightColor.z > 1e-3f;
    }

    private static boolean updateEndFlash(ClientLevel level, float partialTick) {
        var minecraft = Minecraft.getInstance();
        var state = level.endFlashState();

        if (minecraft.options.hideLightningFlash().get() || state == null) {
            return false;
        }

        float intensity = state.getIntensity(partialTick);

        if (minecraft.gui.hud.getBossOverlay().shouldCreateWorldFog()) {
            intensity /= 3;
        }

        skyMatrix.rotateX((float) Math.toRadians(state.getXAngle()));
        skyMatrix.rotateY((float) Math.toRadians((double) state.getYAngle() + 180));
        minecraft.gameRenderer.gameRenderState().lightmapRenderState.skyLightColor.mul(END_FLASH_BRIGHTNESS * intensity, lightColor);
        return true;
    }

    private static boolean updateSunOrMoon(ClientLevel level, float partialTick) {
        var info = SkyLightInfoLoader.getRegistry().get(level.dimension().identifier());
        var sky = Minecraft.getInstance().gameRenderer.gameRenderState().levelRenderState.skyRenderState;

        if (info == null || sky.skybox != DimensionType.Skybox.OVERWORLD) {
            return false;
        }

        float step = (float) Math.toRadians(ANGLE_STEP);
        float horizonAngle = Mth.positiveModulo((float) (Math.PI / 2) + sky.sunAngle, 2 * PI);
        boolean isDay = horizonAngle < PI;
        float lightAngle = isDay ? horizonAngle : horizonAngle - PI;

        skyMatrix.rotateX(-(float) Math.rint(lightAngle / step) * step);
        skyMatrix.rotateY((float) Math.toRadians(90));

        if (isDay) {
            var sunriseColor = sky.sunriseAndSunsetColor;
            info.sunColor().lerp(new Vector3f(sunriseColor.x(), sunriseColor.y(), sunriseColor.z()), Math.clamp(sunriseColor.w(), 0f, 1f), lightColor);
        } else {
            info.moonColor().mul(DimensionType.MOON_BRIGHTNESS_PER_PHASE[sky.moonPhase.index()], lightColor);
        }

        lightColor.mul((float) Math.sqrt(Math.max((float) Math.sin(lightAngle), 0f)));
        lightColor.mul(Math.clamp(1 - level.getRainLevel(partialTick) * 0.75f - level.getThunderLevel(partialTick) * 0.75f, 0f, 1f));
        lightColor.mul(info.brightness());
        return true;
    }

    /** Frees the shadow maps, until the next {@link #prepare} that has light. */
    public static void stop() {
        isRendered = false;
        shadows.close();
    }

    /** For everything that happens outside of render passes. */
    public static void prepare(LightFrame frame) {
        if (!VibrancySettings.skyLightEnabled) {
            stop();
            return;
        }

        var level = Minecraft.getInstance().level;
        isRendered = level != null && updateLight(level, frame.partialTick);

        if (isRendered) {
            shadows.update(skyMatrix, frame);
        }
    }

    public static void render(RenderPass pass, LightFrame frame, boolean translucent) {
        if (!isRendered && !SurfaceShading.INSTANCE.getHasSkySheen()) {
            return;
        }

        var pipeline = isRendered ? LightPipelines.INSTANCE.skyLight(shadows, null, translucent) : LightPipelines.INSTANCE.skySheen(translucent);

        if (!LightPipelines.INSTANCE.use(pass, pipeline)) {
            return;
        }

        BlockLightRenderer.INSTANCE.bindTerrainTextures(pass);

        int flags = isRendered ? shadows.bind(pass) : 0;

        VisibleTerrainKt.drawVisibleTerrain(pass, pipeline, translucent, region -> {
            PushConstants.INSTANCE.begin()
                    .mat4(shadows.getShadowMatrix())
                    .vec4(
                            region.getOriginX() - frame.camera.intX,
                            region.getOriginY() - frame.camera.intY,
                            region.getOriginZ() - frame.camera.intZ,
                            flags
                    )
                    .vec4(lightDirection.x, lightDirection.y, lightDirection.z, frame.ageOf(region))
                    .vec4(lightColor.x, lightColor.y, lightColor.z, region.getId())
                    .push(pass);
            return Unit.INSTANCE;
        });
    }

    public static void renderEntities(RenderPass pass, LightFrame frame, boolean translucent) {
        if (!isRendered || !VibrancySettings.skyLightOnEntities) {
            return;
        }

        var camera = new Vec3(frame.camera.x, frame.camera.y, frame.camera.z);
        int flags = shadows.bind(pass);
        VertexFormat format = null;
        boolean isUsable = false;

        // the same as EntityGeometry.drawBatches, without a lambda for everything that differs
        for (EntityBatch batch : EntityGeometry.INSTANCE.getBatches()) {
            if (batch.key.isTranslucent != translucent || !batch.getHasLightLevel()) {
                continue;
            }

            if (batch.key.format != format) {
                format = batch.key.format;
                isUsable = LightPipelines.INSTANCE.use(pass, LightPipelines.INSTANCE.skyLight(shadows, format, translucent));

                if (isUsable) {
                    EntityGeometry.INSTANCE.bindVertices(pass);
                }
            }

            if (isUsable) {
                renderBatch(pass, batch, camera, flags);
            }
        }
    }

    private static void renderBatch(RenderPass pass, EntityBatch batch, Vec3 camera, int flags) {
        batch.bindTexture(pass);

        // most are close enough to get all of the light and can be drawn together
        for (int part = 0; part < batch.getSize(); part++) {
            var entity = batch.entry(part);

            if (entity.isVisible && entityStrength(entity, camera) == 1f) {
                batch.collect(part);
            }
        }

        if (!QuadDraws.INSTANCE.isEmpty()) {
            pushEntityConstants(pass, flags, 1f);
            QuadDraws.INSTANCE.draw(pass);
        }

        for (int part = 0; part < batch.getSize(); part++) {
            var entity = batch.entry(part);
            float strength = entityStrength(entity, camera);

            if (entity.isVisible && strength > 0f && strength < 1f) {
                batch.collect(part);
                pushEntityConstants(pass, flags, strength);
                QuadDraws.INSTANCE.draw(pass);
            }
        }
    }

    private static void pushEntityConstants(RenderPass pass, int flags, float strength) {
        PushConstants.INSTANCE.begin()
                .mat4(shadows.getShadowMatrix())
                .vec4(0f, 0f, 0f, flags)
                .vec4(lightDirection.x, lightDirection.y, lightDirection.z, 0f)
                .vec4(lightColor.x * strength, lightColor.y * strength, lightColor.z * strength, 0f)
                .push(pass);
    }

    /** Entities further away than their shadows reach are not lit, so the light on them fades out before that. */
    private static float entityStrength(EntityGeometry.Entry entity, Vec3 camera) {
        float distance = (float) Math.sqrt(entity.bounds.distanceToSqr(camera));
        float end = VibrancySettings.skyLightEntityShadowDistance;
        return Math.clamp((end - distance) / (end * 0.25f), 0f, 1f);
    }
}
