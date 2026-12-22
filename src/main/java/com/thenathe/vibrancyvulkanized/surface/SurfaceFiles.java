package com.thenathe.vibrancyvulkanized.surface;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import org.slf4j.Logger;

/**
 * Reads {@code rtx/surface/<block>.json}, where a resource pack can say what a block's surface is like if
 * {@link SurfaceMaterial#of} gets it wrong. Both {@code roughness} and {@code relief} can be left out.
 */
public final class SurfaceFiles implements ResourceManagerReloadListener {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final FileToIdConverter LISTER = FileToIdConverter.json("rtx/surface");

    /** What a file changes, null for what it leaves out. */
    record Change(Float roughness, Float relief) {
        SurfaceMaterial apply(SurfaceMaterial material) {
            return new SurfaceMaterial(
                    roughness == null ? material.roughness() : roughness,
                    relief == null ? material.relief() : relief
            );
        }
    }

    // replaced as a whole
    private static volatile Map<Identifier, Change> changes = Map.of();

    static Map<Identifier, Change> changes() {
        return changes;
    }

    static Change parse(JsonObject json) {
        return new Change(readNumber(json, "roughness", 0.0F, 1.0F), readNumber(json, "relief", -2.0F, 2.0F));
    }

    private static Float readNumber(JsonObject json, String name, float min, float max) {
        JsonElement value = json.get(name);
        return value == null ? null : (Float) Math.clamp(value.getAsFloat(), min, max);
    }

    @Override
    public void onResourceManagerReload(ResourceManager manager) {
        var loaded = new HashMap<Identifier, Change>();

        LISTER.listMatchingResources(manager).forEach((file, resource) -> {
            try (var reader = resource.openAsReader()) {
                loaded.put(LISTER.fileToId(file), parse(JsonParser.parseReader(reader).getAsJsonObject()));
            } catch (Exception e) {
                LOGGER.error("(Vibrancy) Skipping surface {} from {}", file, resource.sourcePackId(), e);
            }
        });

        changes = loaded;
    }
}
