package net.typho.vibrancy;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.ExtraCodecs;
import org.joml.Vector3fc;
import org.slf4j.Logger;

/** Reads {@code rtx/sky_lights}, where every file is named after the dimension it is for. */
public final class SkyLightInfoLoader implements ResourceManagerReloadListener {
    private static final Logger LOGGER = LogUtils.getLogger();

    public static final SkyLightInfoLoader INSTANCE = new SkyLightInfoLoader();

    public static final FileToIdConverter lister = FileToIdConverter.json("rtx/sky_lights");
    private static volatile Map<Identifier, Info> registry = Collections.emptyMap();

    private SkyLightInfoLoader() {
    }

    public record Info(float brightness, Vector3fc sunColor, Vector3fc moonColor) {
        public static final Codec<Info> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.FLOAT.fieldOf("brightness").forGetter(Info::brightness),
                ExtraCodecs.VECTOR3F.fieldOf("sunColor").forGetter(Info::sunColor),
                ExtraCodecs.VECTOR3F.fieldOf("moonColor").forGetter(Info::moonColor)
        ).apply(instance, Info::new));
    }

    public static Map<Identifier, Info> getRegistry() {
        return registry;
    }

    @Override
    public void onResourceManagerReload(ResourceManager manager) {
        var loaded = new HashMap<Identifier, Info>();

        lister.listMatchingResources(manager).forEach((file, resource) -> {
            try (var reader = resource.openAsReader()) {
                JsonElement json = JsonParser.parseReader(reader);
                loaded.put(lister.fileToId(file), Info.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow(IllegalStateException::new));
            } catch (Exception e) {
                LOGGER.error("(Vibrancy) Skipping sky light {} from {}", file, resource.sourcePackId(), e);
            }
        });

        registry = loaded;
    }
}
