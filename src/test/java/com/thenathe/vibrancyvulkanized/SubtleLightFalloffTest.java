package com.thenathe.vibrancyvulkanized;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thenathe.vibrancyvulkanized.render.SubtleLightFalloff;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SubtleLightFalloffTest {
    private record Offset(int x, int y, int z) {
    }

    @Test
    @DisplayName("gets weaker with distance and never reaches past the neighbours")
    void getsWeakerWithDistance() {
        assertEquals(1.0F, SubtleLightFalloff.strength(0, 0, 0));
        assertEquals(0.5F, SubtleLightFalloff.strength(0, -1, 0));
        assertTrue(SubtleLightFalloff.strength(1, 1, 1) >= 0.1F);
        assertTrue(SubtleLightFalloff.strength(1, 1, 1) <= SubtleLightFalloff.strength(1, 1, 0));
        assertEquals(0.0F, SubtleLightFalloff.strength(2, 0, 0));
    }

    @Test
    @DisplayName("visits every neighbour once")
    void visitsEveryNeighbourOnce() {
        Map<Offset, Float> visited = new HashMap<>();

        for (int index = 0; index < SubtleLightFalloff.BLOCKS; index++) {
            Offset offset = new Offset(SubtleLightFalloff.offsetX(index), SubtleLightFalloff.offsetY(index), SubtleLightFalloff.offsetZ(index));
            visited.put(offset, SubtleLightFalloff.strengthAt(index));
        }

        assertEquals(27, visited.size());
        visited.forEach((offset, strength) -> assertEquals(SubtleLightFalloff.strength(offset.x, offset.y, offset.z), strength));
    }
}
