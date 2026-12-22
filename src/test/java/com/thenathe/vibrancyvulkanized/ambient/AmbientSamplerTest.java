package com.thenathe.vibrancyvulkanized.ambient;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AmbientSamplerTest {
    private final byte[] tile = new byte[AmbientTile.BYTES];
    private final float[] out = new float[3];

    private void set(int x, int y, int z, int value) {
        int index = AmbientTile.index(x + AmbientTile.MARGIN, y + AmbientTile.MARGIN, z + AmbientTile.MARGIN);
        tile[index] = (byte) value;
        tile[index + 3] = -1;
    }

    @Test
    @DisplayName("blends between blocks")
    void blendsBetweenBlocks() {
        set(4, 4, 4, 0);
        set(5, 4, 4, 255);
        AmbientSampler.sample(tile, 5.0F, 4.5F, 4.5F, out);
        assertEquals(0.5F, out[0], 0.01F);
        AmbientSampler.sample(tile, 5.5F, 4.5F, 4.5F, out);
        assertEquals(1.0F, out[0], 0.01F);
    }

    @Test
    @DisplayName("leaves out blocks without a value")
    void leavesOutBlocksWithoutValue() {
        set(4, 4, 4, 255);
        assertEquals(0.5F, AmbientSampler.sample(tile, 5.0F, 4.5F, 4.5F, out), 0.01F);
        assertEquals(1.0F, out[0], 0.01F);
        assertEquals(0.0F, AmbientSampler.sample(tile, 9.5F, 4.5F, 4.5F, out));
    }

    @Test
    @DisplayName("brightness is added in the game's own curve")
    void addsBrightnessInTheGamesCurve() {
        assertEquals(0.4F, AmbientSampler.addBrightness(0.4F, 0.0F), 1e-4F);
        assertEquals(1.0F, AmbientSampler.addBrightness(1.0F, 0.5F), 1e-4F);
        float level = AmbientSampler.addBrightness(0.0F, 0.25F);
        assertEquals(0.25F, level / (4 - 3 * level), 1e-4F);
    }
}
