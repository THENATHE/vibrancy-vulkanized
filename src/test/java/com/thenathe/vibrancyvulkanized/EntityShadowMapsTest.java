package com.thenathe.vibrancyvulkanized;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.thenathe.vibrancyvulkanized.render.EntityShadowMaps;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EntityShadowMapsTest {
    @Test
    @DisplayName("the texture doubles until it is as large as the device allows")
    void theTextureDoubles() {
        assertEquals(4, EntityShadowMaps.grownRows(0, 1, 113));
        assertEquals(8, EntityShadowMaps.grownRows(4, 5, 113));
        assertEquals(30, EntityShadowMaps.grownRows(4, 30, 113));
        assertEquals(113, EntityShadowMaps.grownRows(64, 65, 113));
        assertEquals(113, EntityShadowMaps.grownRows(64, 113, 113));
    }
}
