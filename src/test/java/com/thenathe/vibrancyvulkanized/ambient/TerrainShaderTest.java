package com.thenathe.vibrancyvulkanized.ambient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TerrainShaderTest {
    private final Identifier replaced = Identifier.fromNamespaceAndPath("litelights", "sodium/block_layer_opaque");

    @AfterEach
    void reset() {
        TerrainShader.follow(List.of());
    }

    @Test
    @DisplayName("one replaced shader is enough to name its mod")
    void oneReplacedShaderNamesItsMod() {
        TerrainShader.follow(List.of(TerrainShader.SODIUM, replaced));
        assertEquals("litelights", TerrainShader.owner());
    }

    @Test
    @DisplayName("the effects come back with Sodium's shader")
    void effectsComeBackWithSodiumsShader() {
        TerrainShader.follow(List.of(replaced, replaced));
        TerrainShader.follow(List.of(TerrainShader.SODIUM, TerrainShader.SODIUM));
        assertNull(TerrainShader.owner());
        assertNull(TerrainShader.unavailableReason());
    }
}
