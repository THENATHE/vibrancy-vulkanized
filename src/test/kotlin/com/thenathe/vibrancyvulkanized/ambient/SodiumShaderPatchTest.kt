package com.thenathe.vibrancyvulkanized.ambient

import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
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
    fun `other shaders are left alone`() {
        assertNull(SodiumShaderPatch.vertex("void main() { gl_Position = vec4(0.0); }"))
        assertNull(SodiumShaderPatch.fragment("void main() {}"))
    }
}
