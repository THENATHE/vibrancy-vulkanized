package com.thenathe.vibrancyvulkanized.surface

import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SurfaceMaterialTest {
    private fun roughness(block: String, sound: String?) = SurfaceMaterial.of(block, sound).roughness

    @Test
    fun `smooth blocks are smoother than rough ones`() {
        val fromSmoothToRough = listOf(
            roughness("glass", "glass"),
            roughness("iron_block", "iron"),
            roughness("deepslate_tiles", "deepslate_tiles"),
            roughness("stone", "stone"),
            roughness("dirt", "gravel"),
            roughness("white_wool", "wool")
        )

        assertEquals(fromSmoothToRough.sorted(), fromSmoothToRough)
    }

    @Test
    fun `names tell apart blocks that sound like stone`() {
        assertTrue(roughness("polished_andesite", "stone") < roughness("andesite", "stone"))
        assertTrue(roughness("white_glazed_terracotta", "stone") < roughness("white_terracotta", "stone"))
        assertTrue(roughness("white_concrete", "stone") < roughness("white_concrete_powder", "sand"))
    }

    @Test
    fun `polishing never makes a block rougher`() {
        assertEquals(roughness("polished_deepslate", "polished_deepslate"), roughness("deepslate", "polished_deepslate"))
    }

    @Test
    fun `unknown blocks have a surface too`() {
        val material = SurfaceMaterial.of("something", "a_mods_own_sound")
        assertEquals(material, SurfaceMaterial.of("something", null))
        assertTrue(material.roughness in 0.5f..1f)
    }

    @Test
    fun `a file changes only what it names`() {
        val material = SurfaceMaterial(0.5f, 1f)
        assertEquals(SurfaceMaterial(0.2f, 1f), parse("""{"roughness": 0.2}""").apply(material))
        assertEquals(SurfaceMaterial(0.5f, -1f), parse("""{"relief": -1}""").apply(material))
        assertNull(parse("{}").roughness)
    }

    @Test
    fun `values out of range are limited`() {
        assertEquals(SurfaceFiles.Change(1f, -2f), parse("""{"roughness": 7, "relief": -9}"""))
        assertThrows(Exception::class.java) { parse("""{"roughness": "shiny"}""") }
    }

    private fun parse(text: String) = SurfaceFiles.parse(JsonParser.parseString(text).asJsonObject)
}
