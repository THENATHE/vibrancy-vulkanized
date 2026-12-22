package com.thenathe.vibrancyvulkanized.ambient

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SodiumShaderPatchTest {
    private fun sodiumShader(extension: String) =
        javaClass.getResourceAsStream("/assets/sodium/shaders/blocks/block_layer_opaque.$extension")!!.use { it.reader().readText() }

    @Test
    fun `the lines fit into Sodium's shaders`() {
        assertNotNull(SodiumShaderPatch.vertex(sodiumShader("vsh")))
        assertNotNull(SodiumShaderPatch.fragment(sodiumShader("fsh")))
    }

    @Test
    fun `extensions come right after the version`() {
        val lines = SodiumShaderPatch.withAddresses("#version 460 core\nvoid main() {}\n").lines()

        assertEquals("#version 460 core", lines[0])
        assertTrue(lines[1].startsWith("#extension") && lines[2].startsWith("#extension"))
        assertEquals("void main() {}", lines[3])
        assertTrue(sodiumShader("fsh").startsWith("#version"))
    }

    @Test
    fun `other shaders are left alone`() {
        assertNull(SodiumShaderPatch.vertex("void main() { gl_Position = vec4(0.0); }"))
        assertNull(SodiumShaderPatch.fragment("void main() {}"))
    }
}
