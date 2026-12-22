package com.thenathe.vibrancyvulkanized;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thenathe.vibrancyvulkanized.render.CubeShadowProjection;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CubeShadowProjectionTest {
    /** The same choice as directionToFace in shadow_map.glsl. */
    private static int faceOf(double x, double y, double z) {
        if (Math.abs(x) >= Math.abs(y) && Math.abs(x) >= Math.abs(z)) {
            return x > 0 ? 0 : 1;
        }

        if (Math.abs(y) >= Math.abs(z)) {
            return y > 0 ? 2 : 3;
        }

        return z > 0 ? 4 : 5;
    }

    private static double[] randomMin(Random random) {
        return new double[] {random.nextDouble(-20, 20), random.nextDouble(-20, 20), random.nextDouble(-20, 20)};
    }

    private static double[] randomMax(Random random, double[] min) {
        return new double[] {min[0] + random.nextDouble(0.1, 18), min[1] + random.nextDouble(0.1, 18), min[2] + random.nextDouble(0.1, 18)};
    }

    @Test
    @DisplayName("no face misses a box that has a point in it")
    void noFaceMissesABox() {
        Random random = new Random(1);

        for (int box = 0; box < 5000; box++) {
            double[] min = randomMin(random);
            double[] max = randomMax(random, min);

            for (int i = 0; i < 20; i++) {
                double x = random.nextDouble(min[0], max[0]);
                double y = random.nextDouble(min[1], max[1]);
                double z = random.nextDouble(min[2], max[2]);
                assertTrue(CubeShadowProjection.isInFace(faceOf(x, y, z), min[0], min[1], min[2], max[0], max[1], max[2]));
            }
        }
    }

    @Test
    @DisplayName("a section off to one side is in few faces")
    void aSectionToOneSideIsInFewFaces() {
        List<Integer> faces = IntStream.range(0, CubeShadowProjection.FACES)
                .filter(face -> CubeShadowProjection.isInFace(face, 8, -4, -4, 16, 4, 4))
                .boxed()
                .toList();
        assertEquals(List.of(0), faces);
    }

    @Test
    @DisplayName("the faces of a box are those it is in")
    void facesOfABoxAreThoseItIsIn() {
        Random random = new Random(2);

        for (int box = 0; box < 1000; box++) {
            double[] min = randomMin(random);
            double[] max = randomMax(random, min);
            int faces = CubeShadowProjection.facesOf(min[0], min[1], min[2], max[0], max[1], max[2]);

            for (int face = 0; face < CubeShadowProjection.FACES; face++) {
                assertEquals(CubeShadowProjection.isInFace(face, min[0], min[1], min[2], max[0], max[1], max[2]), (faces & 1 << face) != 0);
            }

            // a box without any would be left out of the shadow map
            assertTrue(faces != 0);
        }
    }

    @Test
    @DisplayName("radius is measured to the closest point")
    void radiusIsMeasuredToTheClosestPoint() {
        assertTrue(CubeShadowProjection.isInRadius(5, 4, -1, -1, 20, 1, 1));
        assertFalse(CubeShadowProjection.isInRadius(5, 4, 4, 4, 20, 20, 20));
        assertTrue(CubeShadowProjection.isInRadius(0.1, -1, -1, -1, 1, 1, 1));
    }

    @Test
    @DisplayName("sizes match the shader")
    void sizesMatchTheShader() throws IOException {
        String shader = Files.readString(Path.of("src/main/resources/assets/vibrancy/shaders/include/shadow_map.glsl"));
        assertTrue(shader.contains("SHADOW_FACE_SIZE = " + CubeShadowProjection.FACE_SIZE + ".0;"));
    }
}
