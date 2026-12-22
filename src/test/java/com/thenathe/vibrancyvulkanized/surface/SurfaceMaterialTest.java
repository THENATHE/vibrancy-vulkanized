package com.thenathe.vibrancyvulkanized.surface;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SurfaceMaterialTest {
    private static float roughness(String block, String sound) {
        return SurfaceMaterial.of(block, sound).roughness();
    }

    private static SurfaceFiles.Change parse(String text) {
        return SurfaceFiles.parse(JsonParser.parseString(text).getAsJsonObject());
    }

    @Test
    @DisplayName("smooth blocks are smoother than rough ones")
    void smoothBlocksAreSmootherThanRoughOnes() {
        List<Float> fromSmoothToRough = List.of(
                roughness("glass", "glass"),
                roughness("iron_block", "iron"),
                roughness("deepslate_tiles", "deepslate_tiles"),
                roughness("stone", "stone"),
                roughness("dirt", "gravel"),
                roughness("white_wool", "wool")
        );

        assertEquals(fromSmoothToRough.stream().sorted().toList(), fromSmoothToRough);
    }

    @Test
    @DisplayName("names tell apart blocks that sound like stone")
    void namesTellApartBlocksThatSoundLikeStone() {
        assertTrue(roughness("polished_andesite", "stone") < roughness("andesite", "stone"));
        assertTrue(roughness("white_glazed_terracotta", "stone") < roughness("white_terracotta", "stone"));
        assertTrue(roughness("white_concrete", "stone") < roughness("white_concrete_powder", "sand"));
    }

    @Test
    @DisplayName("polishing never makes a block rougher")
    void polishingNeverMakesBlockRougher() {
        assertEquals(roughness("polished_deepslate", "polished_deepslate"), roughness("deepslate", "polished_deepslate"));
    }

    @Test
    @DisplayName("unknown blocks have a surface too")
    void unknownBlocksHaveSurface() {
        SurfaceMaterial material = SurfaceMaterial.of("something", "a_mods_own_sound");
        assertEquals(material, SurfaceMaterial.of("something", null));
        assertTrue(material.roughness() >= 0.5F && material.roughness() <= 1.0F);
    }

    @Test
    @DisplayName("a file changes only what it names")
    void fileChangesOnlyWhatItNames() {
        var material = new SurfaceMaterial(0.5F, 1.0F);
        assertEquals(new SurfaceMaterial(0.2F, 1.0F), parse("{\"roughness\": 0.2}").apply(material));
        assertEquals(new SurfaceMaterial(0.5F, -1.0F), parse("{\"relief\": -1}").apply(material));
        assertNull(parse("{}").roughness());
    }

    @Test
    @DisplayName("values out of range are limited")
    void valuesOutOfRangeAreLimited() {
        assertEquals(new SurfaceFiles.Change(1.0F, -2.0F), parse("{\"roughness\": 7, \"relief\": -9}"));
        assertThrows(Exception.class, () -> parse("{\"roughness\": \"shiny\"}"));
    }
}
