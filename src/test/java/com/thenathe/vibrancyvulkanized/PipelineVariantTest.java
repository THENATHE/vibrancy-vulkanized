package com.thenathe.vibrancyvulkanized;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.thenathe.vibrancyvulkanized.render.LightPipelines.Variant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PipelineVariantTest {
    @Test
    @DisplayName("names say everything that a variant differs in")
    void namesSayEverythingThatAVariantDiffersIn() {
        assertEquals("depth", new Variant("raytraced_light/shadow_map", "depth").toString());
        assertEquals(
                "shadow_maps_translucent_spherical_fog_faux_pbr",
                new Variant("raytraced_light/render", "SHADOW_MAPS", true, true, "_faux_pbr").toString());

        List<String> names = new ArrayList<>();

        for (boolean translucent : new boolean[] {false, true}) {
            for (boolean fog : new boolean[] {false, true}) {
                for (String shading : List.of("", "_raking_light")) {
                    names.add(new Variant("sky_light/render", "SHADOW_MAPS", translucent, fog, shading).toString());
                }
            }
        }

        assertEquals(names.size(), Set.copyOf(names).size());
    }
}
