package com.thenathe.vibrancyvulkanized.rt;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RayBudgetTest {
    private static final List<Double> DISTANCES = List.of(1.0, 4.0, 9.0, 16.0, 25.0);

    /** The share a tenth of a second later, for a light that could use both. */
    private static float share(Float current, boolean wanted) {
        return RayBudget.share(current, wanted, true, true, 0.1F);
    }

    @Test
    @DisplayName("the nearest lights are chosen")
    void theNearestLightsAreChosen() {
        assertEquals(2, RayBudget.count(DISTANCES, 2, 100));
        assertEquals(5, RayBudget.count(DISTANCES, 100, 100));
        assertEquals(0, RayBudget.count(List.of(), 8, 100));
    }

    @Test
    @DisplayName("lights further away than the distance are left out")
    void lightsFurtherAwayThanTheDistanceAreLeftOut() {
        assertEquals(3, RayBudget.count(DISTANCES, 100, 3));
        assertEquals(2, RayBudget.count(DISTANCES, 2, 3));
        assertEquals(0, RayBudget.count(DISTANCES, 100, 0));
    }

    @Test
    @DisplayName("a light changes over half a second")
    void aLightChangesOverHalfASecond() {
        assertEquals(0.2F, share(0.0F, true), 1.0e-5F);
        assertEquals(0.8F, share(1.0F, false), 1.0e-5F);

        float share = 1;
        for (int i = 0; i < 6; i++) {
            share = share(share, false);
        }
        assertEquals(0.0F, share);
    }

    @Test
    @DisplayName("a light that comes into view doesn't change")
    void aLightThatComesIntoViewDoesNotChange() {
        assertEquals(1.0F, share(null, true));
        assertEquals(0.0F, share(null, false));
    }

    @Test
    @DisplayName("a light is never without shadows it can use")
    void aLightIsNeverWithoutShadowsItCanUse() {
        assertEquals(0.0F, RayBudget.share(1.0F, true, false, true, 0.1F));
        assertEquals(1.0F, RayBudget.share(1.0F, false, true, false, 0.1F));
        assertEquals(1.0F, RayBudget.share(null, false, true, false, 0.1F));
        assertEquals(0.0F, RayBudget.share(0.5F, false, true, true, 10.0F));
    }
}
