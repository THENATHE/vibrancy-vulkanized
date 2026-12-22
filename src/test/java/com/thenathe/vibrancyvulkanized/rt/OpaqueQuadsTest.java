package com.thenathe.vibrancyvulkanized.rt;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OpaqueQuadsTest {
    private static final int[][] CORNERS = {{0, 0}, {0, 1}, {1, 1}, {1, 0}};

    private static float[] top(int x, float y, int z) {
        return top(x, y, z, 0);
    }

    /** The top of a block, seen from above. {@code first} is the corner it starts with. */
    private static float[] top(int x, float y, int z, int first) {
        float[] quad = new float[12];
        for (int i = 0; i < 4; i++) {
            int[] corner = CORNERS[(i + first) % 4];
            quad[i * 3] = x + corner[0];
            quad[i * 3 + 1] = y;
            quad[i * 3 + 2] = z + corner[1];
        }
        return quad;
    }

    private static float[] reversed(float[] quad) {
        float[] reversed = new float[12];
        for (int corner = 0; corner < 4; corner++) {
            System.arraycopy(quad, (3 - corner) * 3, reversed, corner * 3, 3);
        }
        return reversed;
    }

    private static List<float[]> join(List<float[]> quads) {
        OpaqueQuads joined = new OpaqueQuads();
        quads.forEach(joined::add);
        return joined.join();
    }

    /** Twice the area as a vector, which points to where the quad is seen from. */
    private static float[] normal(float[] quad) {
        float[] a = new float[3];
        float[] b = new float[3];
        for (int axis = 0; axis < 3; axis++) {
            a[axis] = quad[6 + axis] - quad[axis];
            b[axis] = quad[9 + axis] - quad[3 + axis];
        }
        return new float[] {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double area(float[] quad) {
        double sum = 0;
        for (float part : normal(quad)) {
            sum += Math.abs(part);
        }
        return sum / 2;
    }

    /** Where the corners are along one axis. */
    private static Set<Float> along(float[] quad, int axis) {
        return IntStream.range(0, 4).mapToObj(corner -> quad[corner * 3 + axis]).collect(Collectors.toSet());
    }

    private static boolean isBetween(float value, float[] quad, int axis) {
        Set<Float> ends = along(quad, axis);
        return ends.stream().anyMatch(end -> end < value) && ends.stream().anyMatch(end -> end > value);
    }

    @Test
    @DisplayName("flat ground becomes one quad")
    void flatGroundBecomesOneQuad() {
        List<float[]> quads = join(IntStream.range(0, 256).mapToObj(cell -> top(cell % 16, 4, cell / 16, cell % 4)).toList());
        assertEquals(1, quads.size());
        assertArrayEquals(new float[] {0, 512, 0}, normal(quads.getFirst()), 0);
        assertEquals(Set.of(0.0F, 16.0F), along(quads.getFirst(), 0));
        assertEquals(Set.of(4.0F), along(quads.getFirst(), 1));
    }

    @Test
    @DisplayName("holes and heights stay")
    void holesAndHeightsStay() {
        List<Integer> solid = IntStream.range(0, 256).filter(cell -> cell % 7 != 0).boxed().toList();
        List<float[]> quads = join(solid.stream().map(cell -> top(cell % 16, cell < 128 ? 4 : 4.5F, cell / 16)).toList());
        assertEquals((double) solid.size(), quads.stream().mapToDouble(OpaqueQuadsTest::area).sum());
        // every block is covered exactly once
        for (int cell = 0; cell < 256; cell++) {
            float x = cell % 16 + 0.5F;
            float z = cell / 16 + 0.5F;
            List<float[]> covering = quads.stream().filter(quad -> isBetween(x, quad, 0) && isBetween(z, quad, 2)).toList();
            assertEquals(solid.contains(cell) ? 1 : 0, covering.size());
            for (float[] quad : covering) {
                assertEquals(cell < 128 ? 4 : 4.5F, quad[1]);
            }
        }
    }

    @Test
    @DisplayName("faces seen from different sides are not joined")
    void facesSeenFromDifferentSidesAreNotJoined() {
        List<float[]> quads = join(List.of(top(0, 1, 0), reversed(top(1, 1, 0))));
        assertEquals(List.of(-2.0F, 2.0F), quads.stream().map(quad -> normal(quad)[1]).sorted().toList());
    }

    @Test
    @DisplayName("every direction keeps its side")
    void everyDirectionKeepsItsSide() {
        List<List<float[]>> sides = List.of(
                List.of(top(3, 2, 5), top(4, 2, 5)),
                List.of(reversed(top(3, 2, 5)), reversed(top(4, 2, 5))));
        for (int turn = 0; turn < 3; turn++) {
            int axis = turn;
            // the axes change places in a circle, which keeps the side
            UnaryOperator<float[]> turned = quad -> {
                float[] result = new float[12];
                for (int i = 0; i < 12; i++) {
                    result[i] = quad[i / 3 * 3 + (i % 3 + axis) % 3];
                }
                return result;
            };
            for (List<float[]> quads : sides) {
                float[] expected = normal(turned.apply(quads.getFirst()));
                for (int i = 0; i < 3; i++) {
                    expected[i] *= 2;
                }
                List<float[]> joined = join(quads.stream().map(turned).toList());
                assertEquals(1, joined.size());
                assertArrayEquals(expected, normal(joined.getFirst()), 0);
            }
        }
    }

    @Test
    @DisplayName("other shapes are left as they are")
    void otherShapesAreLeftAsTheyAre() {
        float[] slope = {0, 0, 0, 0, 1, 1, 1, 1, 1, 1, 0, 0};
        float[] half = {0, 1, 0, 0, 1, 0.5F, 1, 1, 0.5F, 1, 1, 0};
        List<float[]> quads = join(List.of(slope, half));
        assertEquals(2, quads.size());
        assertArrayEquals(slope, quads.get(0));
        assertArrayEquals(half, quads.get(1));
    }
}
