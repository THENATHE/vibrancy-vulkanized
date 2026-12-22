package com.thenathe.vibrancyvulkanized.render;

import com.thenathe.vibrancyvulkanized.VibrancySettings;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.phys.Vec3;
import net.typho.vibrancy.SkyLight;
import net.typho.vibrancy.storage.RaytracedLight;
import org.joml.Vector3f;

/**
 * The round shadows the game draws under entities. They go where a light casts a real one, and stay everywhere else, as an
 * entity without any looks like it floats.
 */
public final class VanillaEntityShadows {
    private VanillaEntityShadows() {
    }

    /** To be called between the game extracting {@code state} and drawing it. */
    public static void update(EntityRenderState state, Vec3 camera) {
        if (!VibrancySettings.hideVanillaEntityShadows || state.shadowPieces.isEmpty()) {
            return;
        }

        float remaining = 1 - realShadowStrength(state, camera);

        if (remaining <= 0) {
            state.shadowPieces.clear();
        } else if (remaining < 1) {
            state.shadowPieces.replaceAll(piece -> new EntityRenderState.ShadowPiece(
                    piece.relativeX(), piece.relativeY(), piece.relativeZ(), piece.shapeBelow(), piece.alpha() * remaining));
        }
    }

    private static float realShadowStrength(EntityRenderState state, Vec3 camera) {
        int skyLevel = state.lightCoords >> 20 & 0xF;
        int skyShadowDistance = VibrancySettings.skyLightEntityShadowDistance;
        boolean isInSkyShadowRange = camera.distanceToSqr(state.x, state.y, state.z) < skyShadowDistance * skyShadowDistance;

        if (SkyLight.INSTANCE.isRendered() && isInSkyShadowRange && skyLevel > 0) {
            Vector3f color = SkyLight.INSTANCE.getLightColor();
            float strength = skyLevel / 4.0F * Math.max(color.x, Math.max(color.y, color.z)) * 10;

            if (strength >= 1) {
                return 1.0F;
            }
        }

        double range = VibrancySettings.entityShadowDistance;
        float strongest = 0.0F;

        for (RaytracedLight light : BlockLightRenderer.getVisible()) {
            if (light.distanceSquared <= range * range) {
                strongest = Math.max(strongest, strengthOf(light, state));
            }
        }

        return strongest;
    }

    /** Reaches 1 well inside of the light, which keeps the game's shadow from appearing at once on the way out. */
    private static float strengthOf(RaytracedLight light, EntityRenderState state) {
        float distance = (float) Math.sqrt(new Vec3(light.x, light.y, light.z).distanceToSqr(state.x, state.y, state.z));
        return Math.clamp((1 - distance / light.info.radius) * 4, 0.0F, 1.0F);
    }
}
