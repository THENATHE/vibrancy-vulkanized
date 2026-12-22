package com.thenathe.vibrancyvulkanized

import com.thenathe.vibrancyvulkanized.render.SubtleLightFalloff
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SubtleLightFalloffTest {
    @Test
    fun `gets weaker with distance and never reaches past the neighbours`() {
        assertEquals(1f, SubtleLightFalloff.strength(0, 0, 0))
        assertEquals(0.5f, SubtleLightFalloff.strength(0, -1, 0))
        assertTrue(SubtleLightFalloff.strength(1, 1, 1) in 0.1f..SubtleLightFalloff.strength(1, 1, 0))
        assertEquals(0f, SubtleLightFalloff.strength(2, 0, 0))
    }

    @Test
    fun `visits every neighbour once`() {
        val visited = mutableMapOf<Triple<Int, Int, Int>, Float>()
        SubtleLightFalloff.forEachBlock { x, y, z, strength -> visited[Triple(x, y, z)] = strength }

        assertEquals(27, visited.size)
        visited.forEach { (offset, strength) -> assertEquals(SubtleLightFalloff.strength(offset.first, offset.second, offset.third), strength) }
    }
}
