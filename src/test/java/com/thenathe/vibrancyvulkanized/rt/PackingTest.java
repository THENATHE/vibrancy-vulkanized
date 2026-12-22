package com.thenathe.vibrancyvulkanized.rt;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

/** The memory layouts that Vulkan and ray_query_term.glsl expect. */
class PackingTest {
    @Test
    @DisplayName("quads keep their corners and shading")
    void quadsKeepTheirCornersAndShading() {
        SectionMesh mesh = new SectionMesh(0, 2);
        float[] corners = {0, 0, 0, 16, 0, 0, 16, 0.0625F, 16, -16, 32, 8};
        float[] uvs = {0, 0, 1, 0, 1, 1, 0, 0.5F};
        mesh.writeOther(1, corners, uvs, 0x7F123456, SectionMesh.KIND_TRANSLUCENT);

        long position = mesh.positions() + SectionMesh.POSITION_BYTES_PER_QUAD;
        for (int corner = 0; corner < 4; corner++) {
            for (int axis = 0; axis < 3; axis++) {
                float stored = MemoryUtil.memGetShort(position + corner * SectionMesh.BYTES_PER_CORNER + axis * 2) / 32767.0F;
                assertEquals(corners[corner * 3 + axis], stored * SectionMesh.SCALE + SectionMesh.CENTRE, 1.0e-4F);
            }
        }

        long shading = mesh.shading() + SectionMesh.SHADING_BYTES_PER_QUAD;
        assertEquals(0, MemoryUtil.memGetInt(shading));
        assertEquals(0xFFFF, MemoryUtil.memGetInt(shading + 4));
        assertEquals(-1, MemoryUtil.memGetInt(shading + 8));
        assertEquals(32768 << 16, MemoryUtil.memGetInt(shading + 12));
        assertEquals(SectionMesh.KIND_TRANSLUCENT << 24 | 0x123456, MemoryUtil.memGetInt(shading + 16));
        mesh.free();
        mesh.free();
    }

    @Test
    @DisplayName("corners too far out are kept in range")
    void cornersTooFarOutAreKeptInRange() {
        SectionMesh mesh = new SectionMesh(1, 0);
        float[] corners = new float[12];
        for (int i = 0; i < corners.length; i++) {
            corners[i] = i % 2 == 0 ? 1000 : -1000;
        }
        mesh.writePosition(0, corners);
        assertEquals((short) 32767, MemoryUtil.memGetShort(mesh.positions()));
        assertEquals((short) -32767, MemoryUtil.memGetShort(mesh.positions() + 2));
        mesh.free();
    }

    @Test
    @DisplayName("alignment works for addresses with the top bit set")
    void alignmentWorksForAddressesWithTheTopBitSet() {
        assertEquals(256, AccelerationStructures.align(1, 256));
        assertEquals(256, AccelerationStructures.align(256, 256));
        assertEquals(-0x7FFFFFFFFFFFFF00L, AccelerationStructures.align(-0x7FFFFFFFFFFFFFFFL, 256));
        assertEquals(-256, AccelerationStructures.align(-256, 256));
    }

    @Test
    @DisplayName("an instance has its place, index, mask, flags and structure")
    void anInstanceHasItsPlaceIndexMaskFlagsAndStructure() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long instance = MemoryUtil.memAddress(stack.malloc(64));
            AccelerationStructures.writeInstance(instance, 0x00ABCDEF, 0x123456789ABCDEF0L, new BlockPos(16, -32, 48), AccelerationStructures.MASK_TERRAIN);

            assertEquals(SectionMesh.SCALE, MemoryUtil.memGetFloat(instance));
            assertEquals(0.0F, MemoryUtil.memGetFloat(instance + 4));
            assertEquals(24.0F, MemoryUtil.memGetFloat(instance + 12));
            assertEquals(-24.0F, MemoryUtil.memGetFloat(instance + 28));
            assertEquals(56.0F, MemoryUtil.memGetFloat(instance + 44));
            assertEquals(0x01ABCDEF, MemoryUtil.memGetInt(instance + 48));
            assertEquals(0, MemoryUtil.memGetInt(instance + 52));
            assertEquals(0x123456789ABCDEF0L, MemoryUtil.memGetLong(instance + 56));
        }
    }

    @Test
    @DisplayName("a light has its position and the section table")
    void aLightHasItsPositionAndTheSectionTable() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long record = MemoryUtil.memAddress(stack.malloc(LightRecord.BYTES));
            LightRecord.write(record, 1, -2, 3, 0x0000000500000006L);

            assertEquals(1.0F, MemoryUtil.memGetFloat(record));
            assertEquals(-2.0F, MemoryUtil.memGetFloat(record + 4));
            assertEquals(3.0F, MemoryUtil.memGetFloat(record + 8));
            assertEquals(6, MemoryUtil.memGetInt(record + 16)); // low half first, like a uvec2
            assertEquals(5, MemoryUtil.memGetInt(record + 20));
        }
    }
}
