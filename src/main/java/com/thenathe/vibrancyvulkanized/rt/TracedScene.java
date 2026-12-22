package com.thenathe.vibrancyvulkanized.rt;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.thenathe.vibrancyvulkanized.render.LightFrame;
import java.util.List;
import java.util.function.LongPredicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.typho.vibrancy.storage.RaytracedLight;
import org.jspecify.annotations.Nullable;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkCommandBuffer;

/**
 * The world as rays see it, shared by the shadows of {@link RayQueryProvider} and by global illumination. The structure
 * covers the nearest lights, whether they are on screen or not, so that turning around doesn't change it. With
 * {@link #hasSurfaces} it also covers what is around the camera.
 */
public final class TracedScene implements AutoCloseable {
    /** How far the camera can get from the origin, in blocks, before everything is placed again. Keeps floats precise. */
    private static final int MAX_ORIGIN_DISTANCE = 64;

    /** Asks a tracer for the light on entities, and is told whether any light has changed. */
    @FunctionalInterface
    public interface EntityLighting {
        void light(SurfaceTracer tracer, boolean isLightChanging);
    }

    private final VulkanDevice device;
    private final boolean hasSurfaces;
    final DeviceMemory memory;
    final AccelerationStructures structures;
    /** Always there while {@link #surfaces} are. */
    private @Nullable SurfaceTracer tracer;
    private @Nullable TracedSurfaces surfaces;
    private @Nullable TracedTerrain terrain;
    private BlockPos origin = BlockPos.ZERO;
    private boolean hasOrigin;
    private int generation;

    TracedScene(VulkanDevice device, boolean hasSurfaces) {
        this.device = device;
        this.hasSurfaces = hasSurfaces;
        memory = new DeviceMemory(device);
        structures = new AccelerationStructures(device, memory);
    }

    boolean hasSurfaces() {
        return hasSurfaces;
    }

    @Nullable TracedTerrain terrain() {
        return terrain;
    }

    BlockPos origin() {
        return origin;
    }

    /** Changes when nothing of the old terrain can be traced against any more. */
    int generation() {
        return generation;
    }

    /** Brings the structure up to date. Returns whether lights have to be looked at again. */
    boolean update(List<? extends RaytracedLight> lights, LightFrame frame) {
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client.level;
        if (level == null) {
            return false;
        }
        if (terrain != null && terrain.isOutdated(client)) {
            closeTerrain();
        }

        if (hasSurfaces && surfaces == null) {
            if (tracer == null) {
                tracer = new SurfaceTracer(memory);
            }
            surfaces = new TracedSurfaces(memory);
        }
        if (terrain == null) {
            terrain = new TracedTerrain(client, level, structures, surfaces);
        }

        SectionPos cameraSection = SectionPos.of(BlockPos.containing(frame.camera.x, frame.camera.y, frame.camera.z));
        boolean lightsChanged = terrain.select(lights, cameraSection);
        if (!hasOrigin || origin.distManhattan(cameraSection.origin()) > MAX_ORIGIN_DISTANCE) {
            hasOrigin = true;
            origin = cameraSection.origin();
            terrain.originChanged();
            lightsChanged = true;
        }

        boolean hasWork = terrain.update();
        if (surfaces != null && surfaces.needsRecording() || hasWork) {
            var encoder = device.createCommandEncoder();
            VkCommandBuffer commands = encoder.allocateAndBeginTransientCommandBuffer();
            if (hasWork) {
                terrain.record(commands, origin);
            }
            if (surfaces != null) {
                surfaces.record(commands, level);
            }
            DeviceMemory.check(VK12.vkEndCommandBuffer(commands), "end the ray tracing commands");
            encoder.execute(commands);
        }

        if (hasWork || lightsChanged) {
            terrain.updateReadiness();
            return true;
        }
        return false;
    }

    /**
     * Sends the rays of this frame for global illumination, after {@link #update}. {@code isVisible} tells which sections
     * were on screen lately.
     */
    public void updateSurfaces(BlockPos camera, LightSources sources, LongPredicate isVisible, EntityLighting entityLighting) {
        if (surfaces == null || tracer == null) {
            return;
        }
        tracer.setOrigin(origin);
        if (terrain == null) {
            return;
        }
        surfaces.schedule(terrain, camera, sources, isVisible, tracer);
        entityLighting.light(tracer, surfaces.raysLastFrame() > 0);
        tracer.draw(structures, sources, surfaces.tableAddress());
    }

    /** The light on surfaces. Null as long as there is none. */
    public @Nullable GpuTextureView getSurfaceLight() {
        return surfaces == null || tracer == null ? null : tracer.view();
    }

    public @Nullable GpuTextureView getEntityLight() {
        return tracer == null ? null : tracer.entityView();
    }

    /** The address of the table that finds the light on surfaces. */
    public long getSurfaceTable() {
        return surfaces == null ? 0L : surfaces.tableAddress();
    }

    void blockChanged(BlockPos pos) {
        if (terrain != null) {
            terrain.blockChanged(pos);
        }
    }

    void lightChanged(long section) {
        if (surfaces != null) {
            surfaces.lightChanged(section);
        }
    }

    void chunkLoaded(int chunkX, int chunkZ) {
        if (terrain != null) {
            terrain.chunkLoaded(chunkX, chunkZ);
        }
    }

    boolean isSettled() {
        return terrain != null && terrain.isSettled() && (surfaces == null || surfaces.isSettled());
    }

    String describe() {
        String description = (terrain == null ? "no terrain" : terrain.describe()) + " total=" + memory.liveBytes() / 1024 + " KB";
        if (surfaces == null || tracer == null) {
            return description;
        }
        return description + " " + surfaces.describe() + " textures=" + tracer.bytes() / 1024 + " KB pace="
                + "%.1f".formatted(tracer.pace().nanosecondsPerRay()) + " ns";
    }

    /** The structure still has the old sections in it until it is built again, and nothing may trace against that. */
    private void closeTerrain() {
        if (terrain != null) {
            terrain.close();
            terrain = null;
        }
        if (surfaces != null) {
            surfaces.close();
            surfaces = null;
        }
        generation++;
    }

    /** Frames that are still being drawn can use all of it, so the game frees it together with their other resources. */
    @Override
    public void close() {
        closeTerrain();
        if (tracer != null) {
            tracer.close();
            tracer = null;
        }
        device.createCommandEncoder().queueForDestroy(() -> {
            structures.close();
            memory.close();
        });
    }
}
