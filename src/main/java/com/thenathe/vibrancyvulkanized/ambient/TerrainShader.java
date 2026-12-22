package com.thenathe.vibrancyvulkanized.ambient;

import com.mojang.logging.LogUtils;
import java.util.Collection;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;

/**
 * Whether terrain is drawn with Sodium's shader or with one that another mod put in its place. {@link AmbientTerrain} only
 * knows how to change Sodium's. Drawing with that instead would take the other mod's look away, so its two effects are off
 * then.
 *
 * <p>The config screen reads this too, so nothing here needs a graphics device.
 */
public final class TerrainShader {
    private static final Logger LOGGER = LogUtils.getLogger();

    static final Identifier SODIUM = Identifier.fromNamespaceAndPath("sodium", "blocks/block_layer_opaque");

    private static String owner;
    private static String reportedOwner;

    private TerrainShader() {
    }

    /** The id of the other mod, null if there is none. Only known once terrain was drawn. */
    static String owner() {
        return owner;
    }

    private static String ownerName() {
        return FabricLoader.getInstance().getModContainer(owner).map(mod -> mod.getMetadata().getName()).orElse(owner);
    }

    /** Takes the shaders of a pipeline that Sodium is about to draw with. */
    static void follow(Collection<Identifier> shaders) {
        String found = null;

        for (Identifier shader : shaders) {
            if (!shader.equals(SODIUM)) {
                found = shader.getNamespace();
                break;
            }
        }

        owner = found;
    }

    /** For when one of the effects is turned on. Says it once for each mod. */
    static void reportOwner() {
        if (owner != null && !owner.equals(reportedOwner)) {
            reportedOwner = owner;
            LOGGER.warn("(Vibrancy) Smooth vanilla light and global illumination are not available, {} draws terrain with a shader of its own", ownerName());
        }
    }

    /** For the config screen, null if both effects can be used. */
    public static Component unavailableReason() {
        return owner == null ? null : Component.translatable("config.vibrancy.unavailable.terrain_shader", ownerName());
    }
}
