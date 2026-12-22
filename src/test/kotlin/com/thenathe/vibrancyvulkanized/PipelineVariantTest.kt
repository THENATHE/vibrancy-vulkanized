package com.thenathe.vibrancyvulkanized

import com.thenathe.vibrancyvulkanized.render.LightPipelines
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PipelineVariantTest {
    @Test
    fun `names say everything that a variant differs in`() {
        assertEquals("depth", LightPipelines.Variant("raytraced_light/shadow_map", "depth").toString())
        assertEquals(
            "shadow_maps_translucent_spherical_fog_faux_pbr",
            LightPipelines.Variant("raytraced_light/render", "SHADOW_MAPS", isTranslucent = true, hasSphericalFog = true, shading = "_faux_pbr").toString()
        )

        val variants = listOf(false, true).flatMap { translucent ->
            listOf(false, true).flatMap { fog -> listOf("", "_raking_light").map { LightPipelines.Variant("sky_light/render", "SHADOW_MAPS", translucent, fog, it) } }
        }
        assertEquals(variants.size, variants.map { it.toString() }.toSet().size)
    }
}
