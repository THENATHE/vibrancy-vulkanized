package com.thenathe.vibrancyvulkanized

import com.thenathe.vibrancyvulkanized.render.EntityMaterials
import net.minecraft.resources.Identifier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EntityMaterialsTest {
    private fun texture(path: String) = Identifier.withDefaultNamespace("textures/entity/$path.png")

    @Test
    fun `metal armour shines and leather doesn't`() {
        assertTrue(EntityMaterials.isMetal(texture("equipment/humanoid/iron")))
        assertTrue(EntityMaterials.isMetal(texture("equipment/horse_body/gold")))
        assertFalse(EntityMaterials.isMetal(texture("equipment/humanoid/leather")))
        assertFalse(EntityMaterials.isMetal(texture("cow/temperate_cow")))
    }

    @Test
    fun `material textures are next to the ones of blocks`() {
        assertEquals("textures/rtx/material/entity/cow/temperate_cow.png", EntityMaterials.materialPath(texture("cow/temperate_cow"))?.path)
        assertNull(EntityMaterials.materialPath(Identifier.withDefaultNamespace("skins/abc")))
    }
}
