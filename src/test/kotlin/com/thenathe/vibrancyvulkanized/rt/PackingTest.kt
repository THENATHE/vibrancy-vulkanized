package com.thenathe.vibrancyvulkanized.rt

import net.minecraft.core.BlockPos
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil

/** The memory layouts that Vulkan and ray_query_term.glsl expect. */
class PackingTest {
    @Test
    fun `quads keep their corners and shading`() {
        val mesh = SectionMesh(0, 2)
        val corners = floatArrayOf(0f, 0f, 0f, 16f, 0f, 0f, 16f, 0.0625f, 16f, -16f, 32f, 8f)
        val uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 0.5f)
        mesh.write(1, corners, uvs, 0x7F123456, SectionMesh.KIND_WATER)

        val position = mesh.positions() + SectionMesh.POSITION_BYTES_PER_QUAD
        for (corner in 0 until 4) {
            for (axis in 0 until 3) {
                val stored = MemoryUtil.memGetShort(position + corner * SectionMesh.BYTES_PER_CORNER + axis * 2) / 32767f
                assertEquals(corners[corner * 3 + axis], stored * SectionMesh.SCALE + SectionMesh.CENTRE, 1e-4f)
            }
        }

        val shading = mesh.shading() + SectionMesh.SHADING_BYTES_PER_QUAD
        assertEquals(0, MemoryUtil.memGetInt(shading))
        assertEquals(0xFFFF, MemoryUtil.memGetInt(shading + 4))
        assertEquals(-1, MemoryUtil.memGetInt(shading + 8))
        assertEquals(32768 shl 16, MemoryUtil.memGetInt(shading + 12))
        assertEquals(SectionMesh.KIND_WATER shl 24 or 0x123456, MemoryUtil.memGetInt(shading + 16))
        mesh.free()
        mesh.free()
    }

    @Test
    fun `corners too far out are kept in range`() {
        val mesh = SectionMesh(1, 0)
        mesh.write(0, FloatArray(12) { if (it % 2 == 0) 1000f else -1000f }, FloatArray(8), 0, SectionMesh.KIND_OPAQUE)
        assertEquals(32767.toShort(), MemoryUtil.memGetShort(mesh.positions()))
        assertEquals((-32767).toShort(), MemoryUtil.memGetShort(mesh.positions() + 2))
        mesh.free()
    }

    @Test
    fun `water is found by the middle of its texture`() {
        val water = listOf(SectionMesh.AtlasArea(0.25f, 0.25f, 0.5f, 0.5f))

        assertTrue(SectionMesh.isWater(floatArrayOf(0.25f, 0.25f, 0.5f, 0.25f, 0.5f, 0.5f, 0.25f, 0.5f), water))
        // the neighbouring sprite shares two of the corners
        assertFalse(SectionMesh.isWater(floatArrayOf(0.5f, 0.25f, 0.75f, 0.25f, 0.75f, 0.5f, 0.5f, 0.5f), water))
        assertFalse(SectionMesh.isWater(FloatArray(8), listOf()))
    }

    @Test
    fun `alignment works for addresses with the top bit set`() {
        assertEquals(256, AccelerationStructures.align(1, 256))
        assertEquals(256, AccelerationStructures.align(256, 256))
        assertEquals(-0x7FFFFFFFFFFFFF00, AccelerationStructures.align(-0x7FFFFFFFFFFFFFFF, 256))
        assertEquals(-256, AccelerationStructures.align(-256, 256))
    }

    @Test
    fun `an instance has its place, index, mask, flags and structure`() {
        MemoryStack.stackPush().use { stack ->
            val instance = MemoryUtil.memAddress(stack.malloc(64))
            AccelerationStructures.writeInstance(instance, 0x00ABCDEF, 0x123456789ABCDEF0, BlockPos(16, -32, 48))

            assertEquals(SectionMesh.SCALE, MemoryUtil.memGetFloat(instance))
            assertEquals(0f, MemoryUtil.memGetFloat(instance + 4))
            assertEquals(24f, MemoryUtil.memGetFloat(instance + 12))
            assertEquals(-24f, MemoryUtil.memGetFloat(instance + 28))
            assertEquals(56f, MemoryUtil.memGetFloat(instance + 44))
            assertEquals(0x01ABCDEF, MemoryUtil.memGetInt(instance + 48))
            assertEquals(0, MemoryUtil.memGetInt(instance + 52))
            assertEquals(0x123456789ABCDEF0, MemoryUtil.memGetLong(instance + 56))
        }
    }

    @Test
    fun `a light has its position and the section table`() {
        MemoryStack.stackPush().use { stack ->
            val record = MemoryUtil.memAddress(stack.malloc(LightRecord.BYTES))
            LightRecord.write(record, 1f, -2f, 3f, 0x0000000500000006)

            assertEquals(1f, MemoryUtil.memGetFloat(record))
            assertEquals(-2f, MemoryUtil.memGetFloat(record + 4))
            assertEquals(3f, MemoryUtil.memGetFloat(record + 8))
            assertEquals(6, MemoryUtil.memGetInt(record + 16)) // low half first, like a uvec2
            assertEquals(5, MemoryUtil.memGetInt(record + 20))
        }
    }
}
