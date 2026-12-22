package com.thenathe.vibrancyvulkanized.rt;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.render.LightFrame;
import com.thenathe.vibrancyvulkanized.render.LightShadowProvider;
import com.thenathe.vibrancyvulkanized.render.PushConstants;
import com.thenathe.vibrancyvulkanized.render.ShadowMapProvider;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.typho.vibrancy.Vibrancy;
import net.typho.vibrancy.storage.RaytracedLight;
import org.jspecify.annotations.Nullable;

/**
 * Terrain shadows from one ray per pixel and light, through the structure in a {@link TracedScene}.
 *
 * <p>The game can't bind acceleration structures or storage buffers, so the shader gets their addresses as push constants.
 */
final class RayQueryProvider implements LightShadowProvider {
    // same as in ray_query_term.glsl
    private static final int FLAG_ONLY_EDGES = 8;

    private final TracedScene scene;
    private final ShadowMapProvider maps;
    private DeviceMemory.@Nullable Buffer lightTable;
    private final Map<RaytracedLight, Long> lightAddresses = new IdentityHashMap<>();
    private int generation;
    private final BindGroupLayout bindGroupLayout = BindGroupLayout.builder()
            .withUniform("u_TransmissionTex", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("u_ShadowTex", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("u_TranslucentDepthTex", UniformType.COMBINED_IMAGE_SAMPLER)
            .build();

    RayQueryProvider(TracedScene scene, ShadowMapProvider maps) {
        this.scene = scene;
        this.maps = maps;
        this.generation = scene.generation();
    }

    @Override
    public String getShaderDefine() {
        return "RAY_QUERY";
    }

    @Override
    public String getFragmentShader() {
        return "raytraced_light/render_ray_query";
    }

    @Override
    public BindGroupLayout getBindGroupLayout() {
        return bindGroupLayout;
    }

    @Override
    public boolean getHasShadowData() {
        return true;
    }

    @Override
    public @Nullable String unavailableReason() {
        return RayTracing.unavailableReason();
    }

    @Override
    public void update(List<? extends RaytracedLight> lights, List<? extends RaytracedLight> visible, LightFrame frame) {
        boolean haveChanged = scene.update(lights, frame);
        if (scene.generation() != generation) {
            generation = scene.generation();
            lightAddresses.clear();
        }
        if (haveChanged) {
            TracedTerrain terrain = scene.terrain();
            uploadLights(terrain == null ? List.of() : terrain.chosenLights(), scene.origin());
        }
    }

    /** The {@code TracedLight} structs of ray_query_term.glsl. */
    private void uploadLights(List<? extends RaytracedLight> lights, BlockPos origin) {
        releaseLightTable();
        lightAddresses.clear();
        if (lights.isEmpty()) {
            return;
        }

        DeviceMemory.Buffer table = scene.memory.upload((long) lights.size() * LightRecord.BYTES, DeviceMemory.STORAGE);
        lightTable = table;
        for (int i = 0; i < lights.size(); i++) {
            RaytracedLight light = lights.get(i);
            long offset = (long) i * LightRecord.BYTES;
            LightRecord.write(table.mapped + offset, (float) (light.x - origin.getX()), (float) (light.y - origin.getY()),
                    (float) (light.z - origin.getZ()), scene.structures.sectionTableAddress());
            lightAddresses.put(light, table.address + offset);
        }
    }

    private void releaseLightTable() {
        if (lightTable != null) {
            lightTable.release();
            lightTable = null;
        }
    }

    @Override
    public boolean isReady(RaytracedLight light) {
        TracedTerrain terrain = scene.terrain();
        return terrain != null && terrain.isReady(light) && lightAddresses.containsKey(light);
    }

    @Override
    public int bind(RenderPass pass, RaytracedLight light) {
        pass.setUniform("u_TransmissionTex",
                Minecraft.getInstance().getTextureManager().getTexture(Vibrancy.transmissionAtlasLocation).textureView(),
                RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
        int flags = maps.bindDepths(pass, light);
        // a map that is waiting to be redrawn could be wrong about what changed
        return VibrancySettings.raysOnlyAtShadowEdges && !maps.isDirty(light) ? flags | FLAG_ONLY_EDGES : flags;
    }

    @Override
    public void writeShadowData(PushConstants constants, RaytracedLight light) {
        constants.longs(scene.structures.sceneAddress(), lightAddresses.get(light));
    }

    /** Sections keep track of their own changes. */
    @Override
    public void invalidate(RaytracedLight light) {
    }

    @Override
    public void release(RaytracedLight light) {
    }

    /** The structure stays, global illumination may still need it. */
    @Override
    public void close() {
        lightAddresses.clear();
        releaseLightTable();
    }
}
