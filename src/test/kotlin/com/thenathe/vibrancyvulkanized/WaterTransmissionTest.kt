package com.thenathe.vibrancyvulkanized

import com.thenathe.vibrancyvulkanized.render.WaterTransmission
import net.minecraft.resources.Identifier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WaterTransmissionTest {
    @Test
    fun `clear water stays clear and the pattern is kept`() {
        assertEquals(255, WaterTransmission.soften(255))
        assertTrue(WaterTransmission.soften(200) > WaterTransmission.soften(80))
    }

    @Test
    fun `the darkest part still lets most light through`() {
        // black water would leave alpha / 255 of the light
        assertTrue(WaterTransmission.soften(0) >= 255 * 0.7)
    }

    @Test
    fun `only the game's water counts`() {
        assertTrue(WaterTransmission.isWater(Identifier.withDefaultNamespace("block/water_flow")))
        assertFalse(WaterTransmission.isWater(Identifier.withDefaultNamespace("block/blue_stained_glass")))
    }
}
