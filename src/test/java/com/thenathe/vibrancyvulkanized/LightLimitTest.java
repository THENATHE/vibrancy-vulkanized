package com.thenathe.vibrancyvulkanized;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thenathe.vibrancyvulkanized.render.LightLimit;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LightLimitTest {
    @Test
    @DisplayName("nothing fades below the limit")
    void nothingFadesBelowTheLimit() {
        assertEquals(1.0F, LightLimit.target(399, 400, 400));
        assertEquals(1.0F, LightLimit.target(0, 1, 1));
    }

    @Test
    @DisplayName("only the last lights fade above it, down to nothing")
    void onlyTheLastLightsFadeAboveIt() {
        assertEquals(1.0F, LightLimit.target(350, 500, 400));
        assertTrue(LightLimit.target(399, 500, 400) < 0.05F);
        assertEquals(0.0F, LightLimit.target(400, 500, 400));

        List<Float> fades = IntStream.rangeClosed(0, 400).mapToObj(rank -> LightLimit.target(rank, 500, 400)).toList();
        assertEquals(fades.stream().sorted(Comparator.reverseOrder()).toList(), fades);
    }

    @Test
    @DisplayName("the nearest light is there at a limit of one")
    void theNearestLightIsThereAtALimitOfOne() {
        assertTrue(LightLimit.target(0, 10, 1) > 0.5F);
    }

    @Test
    @DisplayName("it stops at the target")
    void itStopsAtTheTarget() {
        assertEquals(0.5F, LightLimit.approach(0.0F, 0.5F, 10.0F));
        assertEquals(0.5F, LightLimit.approach(1.0F, 0.5F, 10.0F));
        assertEquals(0.2F, LightLimit.approach(0.0F, 1.0F, 0.1F), 1e-5F);
    }
}
