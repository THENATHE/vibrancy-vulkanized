package com.thenathe.vibrancyvulkanized.render;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.typho.vibrancy.Vibrancy;
import org.jspecify.annotations.Nullable;

/**
 * How shiny entity textures are. For {@code textures/entity/x.png} that is the red channel of
 * {@code textures/rtx/material/entity/x.png} from a resource pack, like for blocks. Metal without one uses its own texture,
 * whose bright parts are the polished ones.
 */
public final class EntityMaterials implements ResourceManagerReloadListener {
    /** Only for the game to tell about reloads. */
    public static final EntityMaterials INSTANCE = new EntityMaterials();

    /** Player skins and other textures that come and go would otherwise pile up. */
    private static final int MAX_CACHED = 512;
    private static final String TEXTURES = "textures/";
    private static final String ENTITY_TEXTURES = "textures/entity/";
    private static final Set<String> METALS = Set.of("iron", "gold", "diamond", "netherite", "chainmail", "copper");

    private static final Map<GpuTextureView, GpuTextureView> cache = new IdentityHashMap<>();

    private EntityMaterials() {
    }

    /** Can load a texture, so not during render passes. */
    public static GpuTextureView of(GpuTextureView texture) {
        if (cache.size() >= MAX_CACHED) {
            cache.clear();
        }

        GpuTextureView material = cache.get(texture);

        if (material == null) {
            material = find(texture);
            cache.put(texture, material);
        }

        return material;
    }

    @SuppressWarnings("deprecation")
    private static GpuTextureView find(GpuTextureView texture) {
        TextureManager textures = Minecraft.getInstance().getTextureManager();
        Identifier id = findId(textures, texture);

        if (id == null) {
            return BlockLightRenderer.getNoMaterial();
        }

        if (id.equals(TextureAtlas.LOCATION_BLOCKS)) {
            return textures.getTexture(Vibrancy.materialAtlasLocation).textureView();
        }

        Identifier material = materialPath(id);

        if (material != null && Minecraft.getInstance().getResourceManager().getResource(material).isPresent()) {
            return textures.getTexture(material).textureView();
        }

        return isMetal(id) ? texture : BlockLightRenderer.getNoMaterial();
    }

    private static @Nullable Identifier findId(TextureManager textures, GpuTextureView texture) {
        for (Map.Entry<Identifier, TextureManager.Entry<?, ?>> entry : textures.byPath.entrySet()) {
            TextureHandle current = entry.getValue().current;

            if (current != null && current.textureView() == texture) {
                return entry.getKey();
            }
        }

        return null;
    }

    public static @Nullable Identifier materialPath(Identifier texture) {
        if (!texture.getPath().startsWith(ENTITY_TEXTURES)) {
            return null;
        }

        return texture.withPath(path -> "textures/rtx/material/" + path.substring(TEXTURES.length()));
    }

    public static boolean isMetal(Identifier texture) {
        String path = texture.getPath();

        if (path.startsWith(ENTITY_TEXTURES)) {
            path = path.substring(ENTITY_TEXTURES.length());
        }

        if (path.endsWith(".png")) {
            path = path.substring(0, path.length() - ".png".length());
        }

        int firstSlash = path.indexOf('/');

        return switch (firstSlash < 0 ? path : path.substring(0, firstSlash)) {
            case "equipment" -> METALS.contains(path.substring(path.lastIndexOf('/') + 1));
            case "iron_golem", "copper_golem" -> true;
            default -> false;
        };
    }

    @Override
    public void onResourceManagerReload(ResourceManager manager) {
        cache.clear();
    }
}
