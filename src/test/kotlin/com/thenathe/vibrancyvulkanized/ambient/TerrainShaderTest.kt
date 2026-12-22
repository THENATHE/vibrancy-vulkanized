package com.thenathe.vibrancyvulkanized.ambient

import net.minecraft.resources.Identifier
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TerrainShaderTest {
    private val replaced = Identifier.fromNamespaceAndPath("litelights", "sodium/block_layer_opaque")

    @AfterEach
    fun reset() = TerrainShader.follow(listOf())

    @Test
    fun `one replaced shader is enough to name its mod`() {
        TerrainShader.follow(listOf(TerrainShader.SODIUM, replaced))
        assertEquals("litelights", TerrainShader.owner)
    }

    @Test
    fun `the effects come back with Sodium's shader`() {
        TerrainShader.follow(listOf(replaced, replaced))
        TerrainShader.follow(listOf(TerrainShader.SODIUM, TerrainShader.SODIUM))
        assertNull(TerrainShader.owner)
        assertNull(TerrainShader.unavailableReason())
    }
}
