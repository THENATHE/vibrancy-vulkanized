package com.thenathe.vibrancyvulkanized.ambient;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.render.EntityBatch;
import com.thenathe.vibrancyvulkanized.render.EntityGeometry;
import com.thenathe.vibrancyvulkanized.render.LightFrame;
import com.thenathe.vibrancyvulkanized.render.LightPipelines;
import com.thenathe.vibrancyvulkanized.render.PushConstants;
import com.thenathe.vibrancyvulkanized.render.QuadDraws;
import com.thenathe.vibrancyvulkanized.rt.SurfaceTracer;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/**
 * Bounced light in colour on mobs and other entities near the camera, as a part of {@link TracedIllumination}. Rays bring
 * back the light around the middle of each, and every face gets what comes from the side it looks to. Without this, and
 * further away, bounced light only makes entities brighter, see {@link AmbientLight#lightCoords}.
 */
public final class EntityIllumination {
    /** Blocks from the camera at which it has faded out. */
    public static final int DISTANCE = 32;
    private static final float FADE_LENGTH = 8.0F;
    /** How fast light follows an entity that moves, as a part of the difference per second. */
    private static final float FOLLOW_SPEED = 12.0F;
    /** How long it takes until it has caught up. */
    private static final float FOLLOW_SECONDS = 0.5F;
    /** Blocks that an entity has to move for its light to be worth another look. */
    private static final double MOVEMENT = 0.1;

    private static final class Slot {
        final int row;
        boolean isUsed = true;
        Vec3 place = Vec3.ZERO;
        /** How much longer to keep following. */
        float secondsLeft;

        Slot(int row) {
            this.row = row;
        }
    }

    /** By the id of the entity. */
    private static final Int2ObjectOpenHashMap<Slot> SLOTS = new Int2ObjectOpenHashMap<>();
    private static final IntArrayList FREE_ROWS = new IntArrayList(SurfaceTracer.MAX_ENTITIES);

    static {
        for (int row = SurfaceTracer.MAX_ENTITIES - 1; row >= 0; row--) {
            FREE_ROWS.add(row);
        }
    }

    private static Vec3 camera = Vec3.ZERO;
    private static long lastFrame;
    /** Null while entities only get brighter. */
    private static GpuTextureView texture;

    private EntityIllumination() {
    }

    static void setTexture(GpuTextureView texture) {
        EntityIllumination.texture = texture;

        if (texture == null) {
            for (Slot slot : SLOTS.values()) {
                FREE_ROWS.add(slot.row);
            }

            SLOTS.clear();
        }
    }

    /** Models are only there to be drawn again while they cast shadows. */
    public static boolean isActive() {
        return texture != null && VibrancySettings.entityShadowsEnabled;
    }

    /** How much of an entity's bounced light comes from here. */
    public static float strengthAt(double x, double y, double z) {
        if (!isActive()) {
            return 0.0F;
        }

        return Math.clamp((DISTANCE - (float) Math.sqrt(camera.distanceToSqr(x, y, z))) / FADE_LENGTH, 0.0F, 1.0F);
    }

    /** Entities that stand still in light that stays the same keep what they have. */
    static void update(LightFrame frame, SurfaceTracer tracer, boolean isLightChanging) {
        camera = new Vec3(frame.camera.x, frame.camera.y, frame.camera.z);
        long now = System.nanoTime();
        float seconds = Math.min((now - lastFrame) / 1e9F, 0.1F);
        lastFrame = now;

        for (Slot slot : SLOTS.values()) {
            slot.isUsed = false;
        }

        for (EntityGeometry.Entry entity : EntityGeometry.INSTANCE.getEntries()) {
            int id = entity.entityId;
            Vec3 center = entity.bounds.getCenter();

            if (id == EntityGeometry.NO_ENTITY || !entity.isVisible || !entity.getHasDraws() || strengthAt(center.x, center.y, center.z) <= 0.0F) {
                continue;
            }

            Slot slot = SLOTS.get(id);
            boolean isNew = slot == null;

            if (isNew) {
                if (FREE_ROWS.isEmpty()) {
                    continue;
                }

                slot = new Slot(FREE_ROWS.popInt());
                SLOTS.put(id, slot);
            }

            slot.isUsed = true;

            if (isLightChanging || slot.place.distanceToSqr(center) > MOVEMENT * MOVEMENT) {
                slot.place = center;
                slot.secondsLeft = FOLLOW_SECONDS;
            }

            if (slot.secondsLeft > 0.0F) {
                slot.secondsLeft -= seconds;
                tracer.lightEntity(center.x, center.y, center.z, slot.row, isNew ? 1.0F : 1 - (float) Math.exp(-seconds * FOLLOW_SPEED));
            }
        }

        for (Slot slot : SLOTS.values()) {
            if (!slot.isUsed) {
                FREE_ROWS.add(slot.row);
            }
        }

        SLOTS.values().removeIf(slot -> !slot.isUsed);
    }

    public static void render(RenderPass pass, boolean translucent) {
        if (!isActive()) {
            return;
        }

        var nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        var linear = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);

        pass.setUniform("u_LightTex", Minecraft.getInstance().gameRenderer.lightmap(), linear);
        pass.setUniform("u_EntityLightTex", texture, nearest);

        VertexFormat format = null;
        boolean isUsable = false;

        for (EntityBatch batch : EntityGeometry.INSTANCE.getBatches()) {
            if (batch.key.isTranslucent != translucent || !batch.getHasLightLevel()) {
                continue;
            }

            // batches with the same format are next to each other
            if (batch.key.format != format) {
                format = batch.key.format;
                isUsable = LightPipelines.INSTANCE.use(pass, LightPipelines.INSTANCE.entityIllumination(format, translucent));

                if (isUsable) {
                    EntityGeometry.INSTANCE.bindVertices(pass);
                }
            }

            if (isUsable) {
                drawBatch(pass, batch);
            }
        }
    }

    private static void drawBatch(RenderPass pass, EntityBatch batch) {
        batch.bindTexture(pass);

        for (int part = 0; part < batch.getSize(); part++) {
            EntityGeometry.Entry entity = batch.entry(part);
            Slot slot = SLOTS.get(entity.entityId);

            if (slot == null || !entity.isVisible) {
                continue;
            }

            Vec3 center = entity.bounds.getCenter();
            float strength = AmbientLight.BOUNCE_GAIN * VibrancySettings.globalIlluminationStrength * strengthAt(center.x, center.y, center.z);

            PushConstants.INSTANCE.begin()
                    .vec4(slot.row, strength, 0.0F, 0.0F)
                    .push(pass);
            batch.collect(part);
            QuadDraws.INSTANCE.draw(pass);
        }
    }
}
