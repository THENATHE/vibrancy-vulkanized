package com.thenathe.vibrancyvulkanized.rt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RayPaceTest {
    private static final float FRAME = 1 / 60.0F;

    private static RayPace paceOf(double nanosecondsPerRay) {
        RayPace pace = new RayPace();
        for (int i = 0; i < 200; i++) {
            pace.measured(100_000 * nanosecondsPerRay, 100_000);
        }
        return pace;
    }

    @Test
    @DisplayName("slow and fast cards spend the same time")
    void slowAndFastCardsSpendTheSameTime() {
        for (double speed : new double[] {3, 30}) {
            RayPace pace = paceOf(speed);
            assertEquals(2.0, pace.rays(FRAME, RayPace.Effort.NORMAL) * speed / 1e6, 0.05);
            assertEquals(4.0, pace.rays(FRAME, RayPace.Effort.URGENT) * speed / 1e6, 0.2);
        }
    }

    @Test
    @DisplayName("a long frame doesn't lead to a longer one")
    void aLongFrameDoesNotLeadToALongerOne() {
        RayPace pace = paceOf(10);
        assertEquals(pace.rays(0.05F, RayPace.Effort.NORMAL), pace.rays(0.5F, RayPace.Effort.NORMAL));
    }

    @Test
    @DisplayName("few rays say nothing about the speed")
    void fewRaysSayNothingAboutTheSpeed() {
        RayPace pace = new RayPace();
        float before = pace.nanosecondsPerRay();
        pace.measured(1e6, 500);
        assertEquals(before, pace.nanosecondsPerRay());
        assertTrue(paceOf(1000).rays(FRAME, RayPace.Effort.NORMAL) > 0);
    }
}
