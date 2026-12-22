package com.thenathe.vibrancyvulkanized.surface;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * What a block's surface is like.
 *
 * @param roughness from 0, a mirror, to 1
 * @param relief how much of the texture's light and dark is taken for bumps and hollows: 0 for a flat surface, below 0 if
 *         the dark parts are the ones that stick out
 */
record SurfaceMaterial(float roughness, float relief) {
    static final SurfaceMaterial FALLBACK = new SurfaceMaterial(0.75F, 0.8F);

    /** By the sounds a block makes, which say what it is made of. Mods and data packs use the same ones. */
    private static final Map<String, SurfaceMaterial> BY_SOUND = Map.ofEntries(
            entry("stone", 0.65F, 1.0F),
            entry("deepslate", 0.65F, 1.0F),
            entry("deepslate_bricks", 0.5F, 1.0F),
            entry("deepslate_tiles", 0.45F, 1.0F),
            entry("polished_deepslate", 0.35F, 0.8F),
            entry("tuff", 0.7F, 1.0F),
            entry("tuff_bricks", 0.55F, 1.0F),
            entry("polished_tuff", 0.4F, 0.8F),
            entry("basalt", 0.6F, 1.0F),
            entry("nether_bricks", 0.5F, 1.0F),
            entry("netherrack", 0.9F, 1.0F),
            entry("mud_bricks", 0.8F, 1.0F),
            entry("packed_mud", 0.8F, 1.0F),
            entry("bone_block", 0.55F, 0.8F),
            entry("decorated_pot", 0.5F, 0.6F),

            entry("metal", 0.25F, 0.4F),
            entry("iron", 0.25F, 0.4F),
            entry("copper", 0.3F, 0.6F),
            entry("copper_bulb", 0.3F, 0.6F),
            entry("copper_grate", 0.35F, 0.4F),
            entry("netherite_block", 0.35F, 0.6F),
            entry("anvil", 0.4F, 0.4F),
            entry("chain", 0.35F, 0.0F),
            entry("lantern", 0.35F, 0.0F),
            entry("lodestone", 0.5F, 0.8F),
            entry("heavy_core", 0.45F, 0.6F),

            entry("glass", 0.08F, 0.0F),
            entry("ice", 0.12F, 0.2F),
            entry("blue_ice", 0.1F, 0.2F),
            entry("brittle_ice", 0.12F, 0.2F),
            entry("frosted_ice", 0.2F, 0.2F),
            entry("packed_ice", 0.15F, 0.2F),
            entry("amethyst_block", 0.25F, 0.6F),
            entry("slime_block", 0.12F, 0.0F),
            entry("honey_block", 0.1F, 0.0F),
            entry("resin", 0.25F, 0.6F),
            entry("resin_bricks", 0.35F, 1.0F),
            entry("froglight", 0.35F, 0.2F),
            // wet
            entry("mud", 0.35F, 0.6F),

            entry("wood", 0.6F, 1.0F),
            entry("bamboo_wood", 0.5F, 1.0F),
            entry("nether_wood", 0.6F, 1.0F),
            entry("cherry_wood", 0.6F, 1.0F),
            entry("chiseled_bookshelf", 0.65F, 0.6F),

            entry("gravel", 0.95F, 0.8F),
            entry("sand", 0.95F, 0.8F),
            entry("suspicious_sand", 0.95F, 0.8F),
            entry("suspicious_gravel", 0.95F, 0.8F),
            entry("soul_sand", 0.95F, 0.8F),
            entry("soul_soil", 0.95F, 0.8F),
            entry("rooted_dirt", 0.95F, 0.8F),
            entry("snow", 0.85F, 0.6F),
            entry("powder_snow", 1.0F, 0.6F),
            entry("wool", 1.0F, 0.6F),
            entry("moss", 1.0F, 0.6F),
            entry("moss_carpet", 1.0F, 0.6F),
            entry("sponge", 1.0F, 0.8F),

            // the ground as well as plants, whose crossed planes have no bumps
            entry("grass", 1.0F, 0.5F),
            entry("crop", 1.0F, 0.0F),
            entry("vine", 1.0F, 0.0F),
            entry("ladder", 0.7F, 0.0F),
            entry("cherry_leaves", 0.85F, 0.3F),
            entry("azalea_leaves", 0.85F, 0.3F),
            entry("poplar_leaves", 0.85F, 0.3F)
    );

    private static Map.Entry<String, SurfaceMaterial> entry(String sound, float roughness, float relief) {
        return Map.entry(sound, new SurfaceMaterial(roughness, relief));
    }

    /** {@code sound} is the name of the block's sounds, null if it has none. {@code block} is the block's own name. */
    static SurfaceMaterial of(String block, String sound) {
        SurfaceMaterial material = sound == null ? FALLBACK : BY_SOUND.getOrDefault(sound, FALLBACK);
        List<String> words = Arrays.asList(block.split("_"));

        // these sound like any other stone
        if (words.contains("glazed")) {
            return new SurfaceMaterial(0.15F, 0.2F);
        }

        if (words.contains("powder")) {
            return material;
        }

        if (words.contains("concrete")) {
            return new SurfaceMaterial(0.55F, material.relief);
        }

        if (words.contains("terracotta")) {
            return new SurfaceMaterial(0.8F, material.relief);
        }

        if (words.contains("leaves")) {
            return new SurfaceMaterial(0.85F, 0.3F);
        }

        if (words.contains("polished") || words.contains("smooth")) {
            return new SurfaceMaterial(Math.min(material.roughness, 0.4F), material.relief);
        }

        return material;
    }
}
