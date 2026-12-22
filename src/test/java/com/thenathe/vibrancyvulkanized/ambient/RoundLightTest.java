package com.thenathe.vibrancyvulkanized.ambient;

import static com.thenathe.vibrancyvulkanized.ambient.TestWorld.MAX;
import static com.thenathe.vibrancyvulkanized.ambient.TestWorld.MIN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RoundLightTest {
    /** A floor with a torch on it. */
    private static TestWorld plain() {
        var world = new TestWorld();
        world.fillLayers(-1, -1, TestWorld.STONE);
        world.set(8, 0, 8, TestWorld.TORCH);
        world.putAll();
        world.solve(true, false);
        return world;
    }

    private static void assertBetween(float min, float max, float value) {
        assertTrue(value >= min && value <= max, () -> value + " should be from " + min + " to " + max);
    }

    @Test
    @DisplayName("light is as strong in every direction")
    void lightIsAsStrongInEveryDirection() {
        TestWorld world = plain();

        // 5 blocks away, once along an axis and once at a slope of 3 to 4
        assertEquals(world.blockLight(13, 0, 8), world.blockLight(11, 0, 12), 0.6F);
        // the game would have 4 levels here
        assertTrue(world.blockLight(13, 0, 13) > 4.5F, () -> "" + world.blockLight(13, 0, 13));
    }

    @Test
    @DisplayName("a floor is as bright as the game makes it on average")
    void floorIsAsBrightAsInTheGameOnAverage() {
        TestWorld world = plain();
        float game = 0.0F;
        float smoothed = 0.0F;

        for (int x = -8; x <= 24; x++) {
            for (int z = -8; z <= 24; z++) {
                game += brightness(Math.max(0, 14 - Math.abs(x - 8) - Math.abs(z - 8)));
                smoothed += brightness(AmbientSampler.shapeBlockLevel(world.blockLight(x, 0, z) / 15) * 15);
            }
        }

        assertEquals(1.0F, smoothed / game, 0.08F);
    }

    private static float brightness(float level) {
        return level / 15 / (4 - level / 5);
    }

    @Test
    @DisplayName("light falls off evenly")
    void lightFallsOffEvenly() {
        TestWorld world = plain();

        for (int distance = 1; distance <= 8; distance++) {
            assertBetween(0.8F, 1.6F, world.blockLight(8 + distance, 0, 8) - world.blockLight(9 + distance, 0, 8));
        }
    }

    @Test
    @DisplayName("walls stop light")
    void wallsStopLight() {
        TestWorld world = plain();
        world.fill(10, 10, MIN, MAX, MIN, MAX, TestWorld.STONE);
        world.putAll();
        world.settle();

        for (int x = 11; x <= 20; x++) {
            assertEquals(0.0F, world.blockLight(x, 0, 8), "at " + x);
        }

        assertTrue(world.blockLight(9, 0, 8) > 11.0F);
    }

    @Test
    @DisplayName("light goes around walls and gets darker on the way")
    void lightGoesAroundWalls() {
        var world = new TestWorld();
        world.fillLayers(-1, -1, TestWorld.STONE);
        world.fillLayers(2, 2, TestWorld.STONE);
        world.fill(10, 10, 0, 1, MIN, 10, TestWorld.STONE);
        world.set(8, 0, 8, TestWorld.TORCH);
        world.putAll();
        world.solve(true, false);

        // straight through the wall it would be 4 blocks, around it more than 6
        float around = 2 * (float) Math.sqrt(4 + 9);
        assertBetween(1.0F, 14.2F - around * RoundLight.STEP / 100.0F + 1.0F, world.blockLight(12, 0, 8));
    }

    @Test
    @DisplayName("light doesn't slip through where two blocks only touch by an edge")
    void lightDoesNotSlipThroughEdges() {
        var world = new TestWorld();
        world.fillLayers(MIN, MAX, TestWorld.STONE);
        world.fill(4, 7, 0, 1, 4, 7, VoxelKind.AIR);
        world.fill(8, 11, 0, 1, 8, 11, VoxelKind.AIR);
        world.set(5, 0, 5, TestWorld.TORCH);
        world.putAll();
        world.solve(true, false);

        assertTrue(world.blockLight(7, 0, 7) > 9.0F);
        assertEquals(0.0F, world.blockLight(8, 0, 8));
    }

    @Test
    @DisplayName("slabs stop light on their closed side")
    void slabsStopLightOnTheirClosedSide() {
        var world = new TestWorld();
        world.fillLayers(4, 4, TestWorld.SLAB);
        world.set(8, 5, 8, TestWorld.TORCH);
        world.putAll();
        world.solve(true, false);

        assertTrue(world.blockLight(8, 4, 8) > 11.0F);
        assertEquals(0.0F, world.blockLight(8, 3, 8));
    }

    @Test
    @DisplayName("a full block that shines lights what is around it but not what is behind a wall")
    void fullBlockLightsWhatIsAroundIt() {
        var world = new TestWorld();
        world.set(8, 0, 8, TestWorld.solidLamp(15));
        world.set(9, 0, 8, TestWorld.STONE);
        world.set(8, 0, 9, TestWorld.solidLamp(3));
        world.putAll();
        world.solve(true, false);

        assertTrue(world.blockLight(7, 0, 8) > 12.0F);
        assertEquals(0.0F, world.blockLight(9, 0, 8));
        assertBetween(7.0F, 12.5F, world.blockLight(10, 0, 8));
    }

    @Test
    @DisplayName("sections agree where they meet")
    void sectionsAgreeWhereTheyMeet() {
        TestWorld world = plain();
        world.set(15, 0, 3, TestWorld.TORCH);
        world.set(17, 0, 5, TestWorld.STONE);
        world.putAll();
        world.settle();

        for (int z = 0; z <= 15; z++) {
            for (int y = 0; y <= 3; y++) {
                assertEquals(world.blockLight(15, y, z), world.blockLightFrom(1, 0, 0, 15, y, z), "15 " + y + " " + z);
                assertEquals(world.blockLight(16, y, z), world.blockLightFrom(0, 0, 0, 16, y, z), "16 " + y + " " + z);
            }
        }
    }

    @Test
    @DisplayName("sky light spreads under a roof and stays full in the open")
    void skyLightSpreadsUnderRoof() {
        var world = new TestWorld();
        world.fillLayers(-1, -1, TestWorld.STONE);
        world.fill(8, MAX, 3, 3, MIN, MAX, TestWorld.STONE);
        world.setSky((x, y, z) -> {
            if (y < 0) {
                return 0;
            }

            if (x < 8 || y > 3) {
                return 15;
            }

            return y == 3 ? 0 : Math.max(0, 15 - (x - 7));
        });
        world.putAll();
        world.solve(true, false);

        assertEquals(15.0F, world.skyLight(2, 0, 8), 0.1F);
        assertBetween(11.0F, 14.0F, world.skyLight(9, 0, 8));
        assertBetween(4.0F, 9.0F, world.skyLight(14, 0, 8));
        assertEquals(0.0F, world.skyLight(25, 0, 8), 0.1F);
    }
}
