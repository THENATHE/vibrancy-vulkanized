package net.typho.vibrancy.storage;

import com.thenathe.vibrancyvulkanized.render.BlockLightRenderer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.typho.vibrancy.BlockLightType;

/** The raytraced lights in a region. Subtle lights are in {@link SubtleLightStorage}, as they reach into neighbouring sections. */
public final class BlockLightStorage implements AutoCloseable {
    public final RenderRegion region;
    public final Map<BlockPos, RaytracedLight> raytracedLights = new LinkedHashMap<>();

    public BlockLightStorage(RenderRegion region) {
        this.region = region;
    }

    private record LightBlock(BlockPos pos, BlockState state) {
    }

    @Override
    public void close() {
        raytracedLights.values().forEach(RaytracedLight::close);
        raytracedLights.clear();
        SubtleLightStorage.onRegionRemoved(region);
    }

    /** Called for the sections in this region. */
    public void updateLights(RenderSection section) {
        var old = takeLights(section);
        var level = Minecraft.getInstance().level;

        if (level == null) {
            return;
        }

        // might've added, removed, or not changed lights, so check them all
        var lights = new ArrayList<LightBlock>();
        boolean hasSubtleLights = false;
        var registry = BlockLightType.Raytraced.registry;
        var subtleRegistry = BlockLightType.Subtle.registry;
        var chunk = level.getChunk(section.getChunkX(), section.getChunkZ());
        int yIndex = chunk.getSectionIndexFromSectionY(section.getChunkY());

        if (yIndex >= 0 && yIndex < chunk.getSections().length) {
            var chunkSection = chunk.getSection(yIndex);

            // the palette can still list blocks that are no longer there
            boolean maybeRaytraced = chunkSection.maybeHas(registry::containsKey);
            boolean maybeSubtle = chunkSection.maybeHas(subtleRegistry::containsKey);

            if (maybeRaytraced || maybeSubtle) {
                for (int x = 0; x < 16; x++) {
                    for (int y = 0; y < 16; y++) {
                        for (int z = 0; z < 16; z++) {
                            BlockState state = chunkSection.getBlockState(x, y, z);

                            if (maybeRaytraced && registry.containsKey(state)) {
                                lights.add(new LightBlock(new BlockPos(x + section.getOriginX(), y + section.getOriginY(), z + section.getOriginZ()), state));
                            }

                            hasSubtleLights = hasSubtleLights || subtleRegistry.containsKey(state);
                        }
                    }
                }
            }
        }

        for (LightBlock light : lights) {
            var info = registry.get(light.state);

            if (info == null) {
                continue;
            }

            RaytracedLight oldLight = old.get(light.pos);

            if (oldLight != null && oldLight.state == light.state && oldLight.info.equals(info)) {
                old.remove(light.pos);
                raytracedLights.put(light.pos, oldLight);
            } else {
                raytracedLights.put(light.pos, new RaytracedLight(light.pos, light.state, info));
            }
        }

        old.values().forEach(RaytracedLight::close);
        SubtleLightStorage.setHasLights(section.getPosition(), hasSubtleLights);
    }

    /** Called for sections in this region and next to it. */
    public void invalidateNear(RenderSection section) {
        for (RaytracedLight light : raytracedLights.values()) {
            if (light.reaches(section)) {
                light.collectDirty = true;
                BlockLightRenderer.INSTANCE.invalidate(light);
            }
        }
    }

    public void onSectionRemoved(RenderSection section) {
        takeLights(section).values().forEach(RaytracedLight::close);
        SubtleLightStorage.onSectionRemoved(section.getPosition());
    }

    private Map<BlockPos, RaytracedLight> takeLights(RenderSection section) {
        var taken = new LinkedHashMap<BlockPos, RaytracedLight>();

        raytracedLights.values().removeIf(light -> {
            boolean isInSection = light.pos.getX() >> 4 == section.getChunkX()
                    && light.pos.getY() >> 4 == section.getChunkY()
                    && light.pos.getZ() >> 4 == section.getChunkZ();

            if (isInSection) {
                taken.put(light.pos, light);
            }

            return isInSection;
        });

        return taken;
    }
}
