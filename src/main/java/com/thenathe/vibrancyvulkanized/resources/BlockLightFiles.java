package com.thenathe.vibrancyvulkanized.resources;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.slf4j.Logger;

/**
 * The block light files of all resource packs, in both formats:
 *
 * <ul>
 * <li>{@code rtx/block_light/<block>.json}, the format of v6. Files for the same block are merged.
 * <li>{@code rtx/block_lights/by_block/<block>.json} and {@code rtx/block_lights/by_block_tag/<tag>.json}, the format of
 * 4.3.8. A file replaces everything below it.
 * </ul>
 *
 * <p>A higher pack wins over a lower one. In the same pack a file for a block wins over one for a tag, and v6 over 4.3.8.
 */
public final class BlockLightFiles {
    private static final Logger LOGGER = LogUtils.getLogger();

    public static final BlockLightFiles EMPTY = new BlockLightFiles(List.of());

    private final List<File> files;

    private BlockLightFiles(List<File> files) {
        this.files = files;
    }

    private record File(Format format, Identifier id, int pack, JsonObject json) {
    }

    /** Within a pack, later ones win. */
    private enum Format {
        LEGACY_TAG("rtx/block_lights/by_block_tag"),
        LEGACY_BLOCK("rtx/block_lights/by_block"),
        BLOCK("rtx/block_light");

        private final FileToIdConverter lister;

        Format(String directory) {
            lister = FileToIdConverter.json(directory);
        }
    }

    /** Files that aren't valid JSON are logged and left out. */
    public static BlockLightFiles read(ResourceManager manager) {
        List<String> packs = manager.listPacks().map(PackResources::packId).toList();
        var files = new ArrayList<File>();

        for (Format format : Format.values()) {
            format.lister.listMatchingResourceStacks(manager).forEach((path, stack) -> {
                for (Resource resource : stack) {
                    try {
                        JsonObject json;

                        try (var reader = resource.openAsReader()) {
                            json = JsonParser.parseReader(reader).getAsJsonObject();
                        }

                        files.add(new File(
                                format,
                                format.lister.fileToId(path),
                                packs.indexOf(resource.sourcePackId()),
                                format == Format.BLOCK ? json : LegacyBlockLight.convert(json)
                        ));
                    } catch (Exception e) {
                        LOGGER.error("(Vibrancy) Skipping {} from {}", path, resource.sourcePackId(), e);
                    }
                }
            });
        }

        files.sort(Comparator.comparingInt(File::pack).thenComparing(File::format));
        return new BlockLightFiles(files);
    }

    public boolean usesTags() {
        return files.stream().anyMatch(file -> file.format == Format.LEGACY_TAG);
    }

    /** What applies to each block, with the topmost file last. {@code blocksInTag} is empty for tags that aren't known (yet). */
    public Map<Identifier, List<JsonObject>> stacks(Function<Identifier, ? extends Collection<Identifier>> blocksInTag) {
        var stacks = new LinkedHashMap<Identifier, List<JsonObject>>();

        for (File file : files) {
            Collection<Identifier> blocks = file.format == Format.LEGACY_TAG ? blocksInTag.apply(file.id) : List.of(file.id);

            for (Identifier block : blocks) {
                List<JsonObject> stack = stacks.computeIfAbsent(block, id -> new ArrayList<>());

                if (file.format != Format.BLOCK) {
                    stack.clear();
                }

                stack.add(file.json);
            }
        }

        return stacks;
    }
}
