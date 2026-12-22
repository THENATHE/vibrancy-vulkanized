package com.thenathe.vibrancyvulkanized;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thenathe.vibrancyvulkanized.render.EntityMaterials;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EntityMaterialsTest {
    private static Identifier texture(String path) {
        return Identifier.withDefaultNamespace("textures/entity/" + path + ".png");
    }

    @Test
    @DisplayName("metal armour shines and leather doesn't")
    void metalArmourShines() {
        assertTrue(EntityMaterials.isMetal(texture("equipment/humanoid/iron")));
        assertTrue(EntityMaterials.isMetal(texture("equipment/horse_body/gold")));
        assertFalse(EntityMaterials.isMetal(texture("equipment/humanoid/leather")));
        assertFalse(EntityMaterials.isMetal(texture("cow/temperate_cow")));
    }

    @Test
    @DisplayName("material textures are next to the ones of blocks")
    void materialTexturesAreNextToTheOnesOfBlocks() {
        Identifier material = EntityMaterials.materialPath(texture("cow/temperate_cow"));
        assertNotNull(material);
        assertEquals("textures/rtx/material/entity/cow/temperate_cow.png", material.getPath());
        assertNull(EntityMaterials.materialPath(Identifier.withDefaultNamespace("skins/abc")));
    }
}
