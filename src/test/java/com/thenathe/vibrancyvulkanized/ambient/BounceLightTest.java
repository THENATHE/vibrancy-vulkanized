package com.thenathe.vibrancyvulkanized.ambient;

import static com.thenathe.vibrancyvulkanized.ambient.TestWorld.MAX;
import static com.thenathe.vibrancyvulkanized.ambient.TestWorld.MIN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BounceLightTest {
    private static final float SLOPE = (float) Math.sqrt(0.5F);

    private final VoxelSun noon = new VoxelSun(0.0F, 1.0F, 0.0F, 1.0F, 1.0F, 1.0F);
    /** Shines through openings on the low x side. */
    private final VoxelSun morning = new VoxelSun(-SLOPE, SLOPE, 0.0F, 1.0F, 1.0F, 1.0F);

    private static TestWorld room() {
        return room(12);
    }

    /** Solid stone with a room cut into it, floor at 0. It starts at 2 along both axes and ends at {@code toX} and 12. */
    private static TestWorld room(int toX) {
        var world = new TestWorld();
        world.fillLayers(MIN, MAX, TestWorld.STONE);
        world.fill(2, toX, 0, 3, 2, 12, VoxelKind.AIR);
        return world;
    }

    @Test
    @DisplayName("a lamp around the corner lights the wall that can see its light")
    void lampLightsAroundTheCorner() {
        TestWorld world = room();
        // a corridor that leaves the room and turns
        world.fill(13, 20, 0, 2, 5, 6, VoxelKind.AIR);
        world.fill(19, 20, 0, 2, 7, 16, VoxelKind.AIR);
        world.set(15, 0, 5, TestWorld.LAMP);
        world.putAll();
        world.solve(false, true);

        float near = world.bounce(20, 0, 8);
        float far = world.bounce(20, 0, 14);
        assertTrue(near > 0.01F, "" + near);
        assertTrue(far < near, far + " " + near);
    }

    @Test
    @DisplayName("nothing gets into a sealed room")
    void nothingGetsIntoSealedRoom() {
        TestWorld world = room();
        world.fill(14, 24, 0, 3, 2, 12, VoxelKind.AIR); // behind a wall of one block
        world.set(11, 1, 7, TestWorld.LAMP);
        world.putAll();
        world.solve(true, true);

        assertTrue(world.bounce(8, 0, 7) > 0.02F);

        for (int x = 14; x <= 24; x++) {
            for (int y = 0; y <= 3; y++) {
                for (int z = 2; z <= 12; z++) {
                    String place = x + " " + y + " " + z;
                    assertEquals(0.0F, world.bounce(x, y, z), place);
                    assertEquals(0.0F, world.blockLight(x, y, z), place);
                }
            }
        }
    }

    @Test
    @DisplayName("light takes the colour of the surface")
    void lightTakesTheColourOfTheSurface() {
        TestWorld world = room();
        world.fill(1, 1, 0, 3, 2, 12, TestWorld.RED);
        world.set(4, 1, 7, TestWorld.LAMP);
        world.putAll();
        world.solve(false, true);

        float near = rednessAt(world, 2);
        assertTrue(near > 1.2F, "" + near);
        assertTrue(near > rednessAt(world, 11));
    }

    private static float rednessAt(TestWorld world, int x) {
        return world.bounce(x, 0, 11, 0) / world.bounce(x, 0, 11, 1);
    }

    @Test
    @DisplayName("the sun bounces into a dark room")
    void sunBouncesIntoDarkRoom() {
        TestWorld world = room();
        world.fill(MIN, 1, 0, MAX, MIN, MAX, VoxelKind.AIR);
        world.fill(1, 1, 0, 3, MIN, MAX, TestWorld.STONE);
        world.fill(1, 1, 0, 2, 6, 8, VoxelKind.AIR);
        world.setSky((x, y, z) -> {
            if (y < 0) {
                return 0;
            }

            if (x < 1) {
                return 15;
            }

            if (x == 1 && z >= 6 && z <= 8 && y < 3) {
                return 14;
            }

            return x >= 2 && x <= 12 && y < 4 && z >= 2 && z <= 12 ? 10 : 0;
        });
        world.putAll();
        world.solve(false, true, morning);

        // the ceiling sees the sunlit floor, which can't see itself
        float inside = world.bounce(5, 3, 7);
        assertTrue(inside > 0.01F, "" + inside);
        // and passes some of it back to the rest of the floor
        float floor = world.bounce(5, 0, 7);
        assertTrue(floor > 0.0F && floor < inside, "" + floor);

        // and stops when the doorway is closed
        world.fill(1, 1, 0, 2, 6, 8, TestWorld.STONE);
        world.putAll();
        world.settle();
        assertEquals(0.0F, world.bounce(5, 3, 7));
    }

    @Test
    @DisplayName("open ground gets nothing from itself")
    void openGroundGetsNothingFromItself() {
        var world = new TestWorld();
        world.fillLayers(MIN, -1, TestWorld.STONE);
        world.setSky((x, y, z) -> y < 0 ? 0 : 15);
        world.putAll();
        world.solve(false, true, noon);
        assertEquals(0.0F, world.bounce(8, 0, 8));

        // but a wall gets some from the ground
        world.fill(8, 8, 0, 4, 0, 15, TestWorld.STONE);
        world.putAll();
        world.settle();
        assertTrue(world.bounce(7, 1, 8) > 0.05F, () -> "" + world.bounce(7, 1, 8));
    }

    @Test
    @DisplayName("corners get less than the middle of a floor")
    void cornersGetLessThanTheMiddle() {
        TestWorld world = room();
        world.set(7, 3, 7, TestWorld.LAMP);
        world.putAll();
        world.solve(false, true);
        assertTrue(world.bounce(2, 3, 2) < world.bounce(6, 3, 6));
    }

    @Test
    @DisplayName("a removed lamp takes its light with it")
    void removedLampTakesItsLightWithIt() {
        TestWorld world = room();
        world.putAll();
        world.solve(true, true);
        assertEquals(0.0F, world.bounce(8, 0, 7));

        world.set(4, 1, 7, TestWorld.LAMP);
        world.put(0, 0, 0);
        world.settle();
        assertTrue(world.bounce(8, 0, 7) > 0.01F);

        world.set(4, 1, 7, VoxelKind.AIR);
        world.put(0, 0, 0);
        world.settle();
        assertEquals(0.0F, world.bounce(8, 0, 7));
        assertEquals(0.0F, world.blockLight(8, 0, 7));
    }

    @Test
    @DisplayName("sections agree where they meet")
    void sectionsAgreeWhereTheyMeet() {
        TestWorld world = room(24);
        world.set(13, 1, 7, TestWorld.LAMP);
        world.putAll();
        world.solve(false, true);

        for (int z = 2; z <= 12; z++) {
            assertEquals(world.bounce(15, 0, z), world.bounceFrom(1, 0, 0, 15, 0, z), "" + z);
            assertEquals(world.bounce(16, 0, z), world.bounceFrom(0, 0, 0, 16, 0, z), "" + z);
        }
    }

    @Test
    @DisplayName("nothing is worked out again unless it has to be")
    void nothingIsWorkedOutAgainWithoutNeed() {
        TestWorld world = room();
        world.set(4, 1, 7, TestWorld.LAMP);
        world.putAll();
        world.solve(true, true);

        world.putAll();
        world.settle();
        assertEquals(List.of(), world.results);
    }
}
