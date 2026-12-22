package com.thenathe.vibrancyvulkanized.rt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thenathe.vibrancyvulkanized.ambient.VoxelSun;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TracedSurfacesTest {
    @Test
    @DisplayName("places in the table are unique within reach")
    void placesInTheTableAreUniqueWithinReach() {
        Set<Integer> places = new HashSet<>();
        for (int x = -9; x <= -1; x++) {
            for (int y = -4; y <= 0; y++) {
                for (int z = 20; z <= 28; z++) {
                    assertTrue(places.add(TracedSurfaces.tableIndex(x, y, z)));
                }
            }
        }

        int period = TracedSurfaces.TABLE_PERIOD / 16;
        assertEquals(TracedSurfaces.tableIndex(1, 2, 3), TracedSurfaces.tableIndex(1 + period, 2 - period, 3));
    }

    @Test
    @DisplayName("no stage waits for one that comes later")
    void noStageWaitsForOneThatComesLater() {
        for (int stage = TracedSurfaces.LIGHT; stage <= TracedSurfaces.FILTER; stage++) {
            assertTrue(TracedSurfaces.requiredStage(stage) <= stage);
        }

        // rays need the last bounce everywhere, but not the pages of others
        assertEquals(TracedSurfaces.GATHER, TracedSurfaces.requiredStage(TracedSurfaces.FILTER - 1));
        assertEquals(TracedSurfaces.FILTER, TracedSurfaces.requiredStage(TracedSurfaces.FILTER));
    }

    @Test
    @DisplayName("only a sun that barely moves is blended")
    void onlyASunThatBarelyMovesIsBlended() {
        VoxelSun sun = new VoxelSun(0, 1, 0, 1, 1, 0.8F);

        assertTrue(TracedSurfaces.isSlowChange(sun, new VoxelSun(0.0872F, 0.9962F, 0, 1, 0.9F, 0.7F)));
        assertFalse(TracedSurfaces.isSlowChange(sun, new VoxelSun(1, 0, 0, 1, 1, 0.8F)));
        assertFalse(TracedSurfaces.isSlowChange(sun, new VoxelSun(0, 1, 0, 0.1F, 0.1F, 0.2F)));
        assertFalse(TracedSurfaces.isSlowChange(sun, null));
    }
}
