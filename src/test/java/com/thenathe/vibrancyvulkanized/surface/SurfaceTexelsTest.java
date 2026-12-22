package com.thenathe.vibrancyvulkanized.surface;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SurfaceTexelsTest {
    private final SurfaceMaterial material = new SurfaceMaterial(0.5F, 1.0F);
    /** A dark column on a bright block. */
    private final float[] groove = texture((x, y) -> x == 8 ? 0.3F : 0.6F);

    private interface Brightness {
        float at(int x, int y);
    }

    /** A sprite of 16 by 16 texels. */
    private static float[] texture(Brightness brightness) {
        var texture = new float[256];

        for (int i = 0; i < texture.length; i++) {
            texture[i] = brightness.at(i % 16, i / 16);
        }

        return texture;
    }

    private byte[] create(float[] brightness) {
        return create(brightness, material);
    }

    private static byte[] create(float[] brightness, SurfaceMaterial material) {
        return SurfaceTexels.create(16, 16, brightness, null, material);
    }

    private static int at(byte[] texels, int x, int y, int channel) {
        return at(texels, x, y, channel, 16);
    }

    private static int at(byte[] texels, int x, int y, int channel, int width) {
        return texels[(y * width + x) * 4 + channel] & 0xFF;
    }

    @Test
    @DisplayName("an even texture is flat")
    void evenTextureIsFlat() {
        var flat = new byte[1024];
        Arrays.fill(flat, (byte) 128);
        assertArrayEquals(flat, create(texture((x, y) -> 0.7F)));
    }

    @Test
    @DisplayName("dark parts are hollows with slopes on both sides")
    void darkPartsAreHollows() {
        byte[] texels = create(groove);
        assertTrue(at(texels, 8, 5, 3) < 128);
        assertTrue(at(texels, 7, 5, 0) < 128, "falls towards the groove");
        assertTrue(at(texels, 9, 5, 0) > 128, "rises behind it");
        assertEquals(128, at(texels, 8, 5, 1), "nothing changes along it");
    }

    @Test
    @DisplayName("relief can be turned around or off")
    void reliefCanBeTurnedAroundOrOff() {
        byte[] inverted = create(groove, new SurfaceMaterial(0.5F, -1.0F));
        assertTrue(at(inverted, 8, 5, 3) > 128);
        assertTrue(at(inverted, 7, 5, 0) > 128);
        byte[] flat = create(groove, new SurfaceMaterial(0.5F, 0.0F));
        assertEquals(128, at(flat, 7, 5, 0));
        assertEquals(128, at(flat, 8, 5, 3));
    }

    @Test
    @DisplayName("slopes at the edge look at the other side of the sprite")
    void slopesAtTheEdgeLookAtTheOtherSide() {
        byte[] texels = create(texture((x, y) -> x == 0 ? 0.3F : 0.6F));
        assertTrue(at(texels, 15, 5, 0) < 128);
        assertTrue(at(texels, 1, 5, 0) > 128);
    }

    @Test
    @DisplayName("holes have no edge")
    void holesHaveNoEdge() {
        byte[] texels = create(texture((x, y) -> x < 8 ? Float.NaN : 0.6F));
        assertEquals(128, at(texels, 8, 5, 0));
        assertEquals(128, at(texels, 3, 5, 0));
        create(texture((x, y) -> Float.NaN));
    }

    @Test
    @DisplayName("a material texture makes its bright parts smoother")
    void materialTextureMakesBrightPartsSmoother() {
        float[] shine = texture((x, y) -> y < 8 ? 1.0F : 0.0F);
        byte[] texels = SurfaceTexels.create(16, 16, texture((x, y) -> 0.5F), shine, material);
        assertTrue(at(texels, 3, 2, 2) < at(texels, 3, 12, 2));
        assertEquals(128, at(texels, 3, 12, 2));
    }

    @Test
    @DisplayName("bumps are as steep in a finer texture")
    void bumpsAreAsSteepInFinerTexture() {
        var brightness = new float[64 * 64];

        for (int i = 0; i < brightness.length; i++) {
            brightness[i] = groove[i / 64 / 4 * 16 + i % 64 / 4];
        }

        byte[] fine = SurfaceTexels.create(64, 64, brightness, null, material);
        assertEquals(at(create(groove), 7, 5, 0), at(fine, 30, 20, 0, 64));
    }

    @Test
    @DisplayName("relief is gone in small mip levels")
    void reliefIsGoneInSmallMipLevels() {
        byte[] texels = create(groove);

        for (int size = 16; size > 1; size /= 2) {
            texels = SurfaceTexels.halve(size, size, texels);
        }

        assertEquals(4, texels.length);
        assertEquals(128.0F, at(texels, 0, 0, 0, 1), 2.0F);
        assertEquals(128.0F, at(texels, 0, 0, 3, 1), 2.0F);
    }
}
