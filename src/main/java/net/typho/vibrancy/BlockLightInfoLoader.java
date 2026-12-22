package net.typho.vibrancy;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.logging.LogUtils;
import com.thenathe.vibrancyvulkanized.resources.BlockLightFiles;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.state.BlockState;
import net.typho.vibrancy.util.JsonInheritance;
import org.slf4j.Logger;

public final class BlockLightInfoLoader implements ResourceManagerReloadListener {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final JsonPrimitive DISABLED = new JsonPrimitive(false);

    public static final BlockLightInfoLoader INSTANCE = new BlockLightInfoLoader();

    public static final Map<Identifier, BlockLightType> registry = new LinkedHashMap<>();
    private static BlockLightFiles files = BlockLightFiles.EMPTY;

    static {
        registry.put(BlockLightType.Raytraced.id, BlockLightType.Raytraced.INSTANCE);
        registry.put(BlockLightType.Subtle.id, BlockLightType.Subtle.INSTANCE);
    }

    private BlockLightInfoLoader() {
    }

    @Override
    public void onResourceManagerReload(ResourceManager manager) {
        files = BlockLightFiles.read(manager);
        load();
    }

    /** Tags belong to the world, so files for them can only be used once one is joined. */
    public static void onTagsLoaded() {
        if (!files.usesTags()) {
            return;
        }

        var raytraced = BlockLightType.Raytraced.registry;
        var subtle = BlockLightType.Subtle.registry;
        load();

        if (!isSame(raytraced, BlockLightType.Raytraced.registry) || !isSame(subtle, BlockLightType.Subtle.registry)) {
            var minecraft = Minecraft.getInstance();

            if (minecraft.level != null) {
                minecraft.levelExtractor.allChanged();
            }
        }
    }

    // the maps themselves would compare their values by identity
    private static <T> boolean isSame(Map<BlockState, T> before, Map<BlockState, T> after) {
        if (before.size() != after.size()) {
            return false;
        }

        for (var entry : before.entrySet()) {
            if (!entry.getValue().equals(after.get(entry.getKey()))) {
                return false;
            }
        }

        return true;
    }

    private static List<Identifier> blocksInTag(Identifier tag) {
        var blocks = new ArrayList<Identifier>();

        for (var block : BuiltInRegistries.BLOCK.getTagOrEmpty(TagKey.create(Registries.BLOCK, tag))) {
            block.unwrapKey().ifPresent(key -> blocks.add(key.identifier()));
        }

        return blocks;
    }

    private static void load() {
        registry.values().forEach(BlockLightType::beginLoading);

        JsonInheritance.resolve(
                files.stacks(BlockLightInfoLoader::blocksInTag),
                (id, e) -> LOGGER.error("(Vibrancy) Skipping block light {}", id, e)
        ).forEach(BlockLightInfoLoader::load);

        registry.values().forEach(BlockLightType::finishLoading);
    }

    private static void load(Identifier id, JsonObject json) {
        // data for other mods is there whether they are installed or not
        if (!BuiltInRegistries.BLOCK.containsKey(id) || DISABLED.equals(json.get("enabled"))) {
            return;
        }

        try {
            JsonElement typeName = json.remove("type");
            Identifier typeId = typeName == null ? BlockLightType.Raytraced.id : Identifier.parse(typeName.getAsString());
            BlockLightType type = registry.get(typeId);

            if (type == null) {
                throw new NoSuchElementException("Block light type " + typeId + " does not exist");
            }

            type.load(id, json);

            if (!json.isEmpty()) {
                LOGGER.warn("(Vibrancy) Extra fields in block light {}: {}", id, json.keySet());
            }
        } catch (Exception e) {
            LOGGER.error("(Vibrancy) Skipping block light {}", id, e);
        }
    }
}
