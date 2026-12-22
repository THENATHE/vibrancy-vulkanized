package com.thenathe.vibrancyvulkanized;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thenathe.vibrancyvulkanized.render.WaterTransmission;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WaterTransmissionTest {
    @Test
    @DisplayName("clear water stays clear and the pattern is kept")
    void clearWaterStaysClear() {
        assertEquals(255, WaterTransmission.soften(255));
        assertTrue(WaterTransmission.soften(200) > WaterTransmission.soften(80));
    }

    @Test
    @DisplayName("the darkest part still lets most light through")
    void theDarkestPartStillLetsMostLightThrough() {
        // black water would leave alpha / 255 of the light
        assertTrue(WaterTransmission.soften(0) >= 255 * 0.7);
    }

    @Test
    @DisplayName("only the game's water counts")
    void onlyTheGamesWaterCounts() {
        assertTrue(WaterTransmission.isWater(Identifier.withDefaultNamespace("block/water_flow")));
        assertFalse(WaterTransmission.isWater(Identifier.withDefaultNamespace("block/blue_stained_glass")));
    }
}
