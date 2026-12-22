package com.thenathe.vibrancyvulkanized.ambient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SodiumShaderPatchTest {
    private String sodiumShader(String extension) throws IOException {
        try (var stream = getClass().getResourceAsStream("/assets/sodium/shaders/blocks/block_layer_opaque." + extension)) {
            assertNotNull(stream);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    @DisplayName("the lines fit into Sodium's shaders")
    void linesFitIntoSodiumsShaders() throws IOException {
        assertNotNull(SodiumShaderPatch.vertex(sodiumShader("vsh")));
        assertNotNull(SodiumShaderPatch.fragment(sodiumShader("fsh")));
    }

    @Test
    @DisplayName("extensions come right after the version")
    void extensionsComeRightAfterTheVersion() throws IOException {
        List<String> lines = SodiumShaderPatch.withAddresses("#version 460 core\nvoid main() {}\n").lines().toList();

        assertEquals("#version 460 core", lines.get(0));
        assertTrue(lines.get(1).startsWith("#extension") && lines.get(2).startsWith("#extension"));
        assertEquals("void main() {}", lines.get(3));
        assertTrue(sodiumShader("fsh").startsWith("#version"));
    }

    @Test
    @DisplayName("other shaders are left alone")
    void leavesOtherShadersAlone() {
        assertNull(SodiumShaderPatch.vertex("void main() { gl_Position = vec4(0.0); }"));
        assertNull(SodiumShaderPatch.fragment("void main() {}"));
    }
}
