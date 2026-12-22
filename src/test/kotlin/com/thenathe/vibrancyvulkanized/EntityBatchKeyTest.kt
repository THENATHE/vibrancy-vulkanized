package com.thenathe.vibrancyvulkanized

import com.mojang.blaze3d.vertex.VertexFormat
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.textures.GpuSampler
import com.mojang.renderpearl.api.textures.GpuTextureView
import com.thenathe.vibrancyvulkanized.render.EntityBatch
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy

/** Models in one batch are drawn with the same state, so whatever makes a difference to that has to be in the key. */
class EntityBatchKeyTest {
    private val format = VertexFormat.builder(0).addAttribute("Position", GpuFormat.RGB32_FLOAT).build()
    private val otherFormat = VertexFormat.builder(0).addAttribute("UV0", GpuFormat.RG32_FLOAT).build()
    private val texture = stub<GpuTextureView>()
    private val sampler = stub<GpuSampler>()

    private inline fun <reified T> stub() = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(T::class.java)) { proxy, method, arguments ->
        when (method.name) {
            "equals" -> proxy === arguments[0]
            "hashCode" -> System.identityHashCode(proxy)
            else -> throw UnsupportedOperationException(method.name)
        }
    } as T

    @Test
    fun `parts of different models share a batch`() {
        val key = EntityBatch.Key(format, texture, sampler, true, false)
        val same = EntityBatch.Key(format, texture, sampler, true, false)

        assertEquals(key, same)
        assertEquals(key.hashCode(), same.hashCode())
    }

    @Test
    fun `nothing that is drawn differently shares a batch`() {
        val key = EntityBatch.Key(format, texture, sampler, true, false)

        assertNotEquals(key, EntityBatch.Key(otherFormat, texture, sampler, true, false))
        assertNotEquals(key, EntityBatch.Key(format, stub(), sampler, true, false))
        assertNotEquals(key, EntityBatch.Key(format, texture, stub(), true, false))
        assertNotEquals(key, EntityBatch.Key(format, texture, sampler, false, false))
        assertNotEquals(key, EntityBatch.Key(format, texture, sampler, true, true))
    }
}
