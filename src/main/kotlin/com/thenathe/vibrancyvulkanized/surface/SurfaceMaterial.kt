package com.thenathe.vibrancyvulkanized.surface

/**
 * What a block's surface is like. [roughness] goes from 0, a mirror, to 1. [relief] says how much of the texture's light and
 * dark is taken for bumps and hollows: 0 for a flat surface, below 0 if the dark parts are the ones that stick out.
 */
data class SurfaceMaterial(val roughness: Float, val relief: Float) {
    companion object {
        private val fallback = SurfaceMaterial(0.75f, 0.8f)

        /** By the sounds a block makes, which say what it is made of. Mods and data packs use the same ones. */
        private val bySound = mapOf(
            "stone" to SurfaceMaterial(0.65f, 1f),
            "deepslate" to SurfaceMaterial(0.65f, 1f),
            "deepslate_bricks" to SurfaceMaterial(0.5f, 1f),
            "deepslate_tiles" to SurfaceMaterial(0.45f, 1f),
            "polished_deepslate" to SurfaceMaterial(0.35f, 0.8f),
            "tuff" to SurfaceMaterial(0.7f, 1f),
            "tuff_bricks" to SurfaceMaterial(0.55f, 1f),
            "polished_tuff" to SurfaceMaterial(0.4f, 0.8f),
            "basalt" to SurfaceMaterial(0.6f, 1f),
            "nether_bricks" to SurfaceMaterial(0.5f, 1f),
            "netherrack" to SurfaceMaterial(0.9f, 1f),
            "mud_bricks" to SurfaceMaterial(0.8f, 1f),
            "packed_mud" to SurfaceMaterial(0.8f, 1f),
            "bone_block" to SurfaceMaterial(0.55f, 0.8f),
            "decorated_pot" to SurfaceMaterial(0.5f, 0.6f),

            "metal" to SurfaceMaterial(0.25f, 0.4f),
            "iron" to SurfaceMaterial(0.25f, 0.4f),
            "copper" to SurfaceMaterial(0.3f, 0.6f),
            "copper_bulb" to SurfaceMaterial(0.3f, 0.6f),
            "copper_grate" to SurfaceMaterial(0.35f, 0.4f),
            "netherite_block" to SurfaceMaterial(0.35f, 0.6f),
            "anvil" to SurfaceMaterial(0.4f, 0.4f),
            "chain" to SurfaceMaterial(0.35f, 0f),
            "lantern" to SurfaceMaterial(0.35f, 0f),
            "lodestone" to SurfaceMaterial(0.5f, 0.8f),
            "heavy_core" to SurfaceMaterial(0.45f, 0.6f),

            "glass" to SurfaceMaterial(0.08f, 0f),
            "ice" to SurfaceMaterial(0.12f, 0.2f),
            "blue_ice" to SurfaceMaterial(0.1f, 0.2f),
            "brittle_ice" to SurfaceMaterial(0.12f, 0.2f),
            "frosted_ice" to SurfaceMaterial(0.2f, 0.2f),
            "packed_ice" to SurfaceMaterial(0.15f, 0.2f),
            "amethyst_block" to SurfaceMaterial(0.25f, 0.6f),
            "slime_block" to SurfaceMaterial(0.12f, 0f),
            "honey_block" to SurfaceMaterial(0.1f, 0f),
            "resin" to SurfaceMaterial(0.25f, 0.6f),
            "resin_bricks" to SurfaceMaterial(0.35f, 1f),
            "froglight" to SurfaceMaterial(0.35f, 0.2f),
            // wet
            "mud" to SurfaceMaterial(0.35f, 0.6f),

            "wood" to SurfaceMaterial(0.6f, 1f),
            "bamboo_wood" to SurfaceMaterial(0.5f, 1f),
            "nether_wood" to SurfaceMaterial(0.6f, 1f),
            "cherry_wood" to SurfaceMaterial(0.6f, 1f),
            "chiseled_bookshelf" to SurfaceMaterial(0.65f, 0.6f),

            "gravel" to SurfaceMaterial(0.95f, 0.8f),
            "sand" to SurfaceMaterial(0.95f, 0.8f),
            "suspicious_sand" to SurfaceMaterial(0.95f, 0.8f),
            "suspicious_gravel" to SurfaceMaterial(0.95f, 0.8f),
            "soul_sand" to SurfaceMaterial(0.95f, 0.8f),
            "soul_soil" to SurfaceMaterial(0.95f, 0.8f),
            "rooted_dirt" to SurfaceMaterial(0.95f, 0.8f),
            "snow" to SurfaceMaterial(0.85f, 0.6f),
            "powder_snow" to SurfaceMaterial(1f, 0.6f),
            "wool" to SurfaceMaterial(1f, 0.6f),
            "moss" to SurfaceMaterial(1f, 0.6f),
            "moss_carpet" to SurfaceMaterial(1f, 0.6f),
            "sponge" to SurfaceMaterial(1f, 0.8f),

            // the ground as well as plants, whose crossed planes have no bumps
            "grass" to SurfaceMaterial(1f, 0.5f),
            "crop" to SurfaceMaterial(1f, 0f),
            "vine" to SurfaceMaterial(1f, 0f),
            "ladder" to SurfaceMaterial(0.7f, 0f),
            "cherry_leaves" to SurfaceMaterial(0.85f, 0.3f),
            "azalea_leaves" to SurfaceMaterial(0.85f, 0.3f),
            "poplar_leaves" to SurfaceMaterial(0.85f, 0.3f)
        )

        /** [sound] is the name of the block's sounds, null if it has none. [block] is the block's own name. */
        fun of(block: String, sound: String?): SurfaceMaterial {
            val material = bySound[sound] ?: fallback
            val words = block.split('_')

            // these sound like any other stone
            return when {
                "glazed" in words -> SurfaceMaterial(0.15f, 0.2f)
                "powder" in words -> material
                "concrete" in words -> SurfaceMaterial(0.55f, material.relief)
                "terracotta" in words -> SurfaceMaterial(0.8f, material.relief)
                "leaves" in words -> SurfaceMaterial(0.85f, 0.3f)
                "polished" in words || "smooth" in words -> material.copy(roughness = minOf(material.roughness, 0.4f))
                else -> material
            }
        }
    }
}
