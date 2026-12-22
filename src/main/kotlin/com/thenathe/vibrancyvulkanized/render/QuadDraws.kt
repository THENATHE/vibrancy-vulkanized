package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.commands.RenderPass
import net.typho.vibrancy.Vibrancy
import org.lwjgl.PointerBuffer
import org.lwjgl.system.MemoryUtil
import java.nio.IntBuffer

/**
 * Draws that are put together anew every time, submitted in as few calls as the device allows. For sets that stay the same
 * there is [DrawList].
 */
object QuadDraws {
    private const val INTS_PER_DRAW = 3

    private var commands = IntArray(256)
    private var count = 0

    // copies of the commands in the layouts that the two kinds of calls take, kept to be filled again
    private var interleaved: IntBuffer = MemoryUtil.memAllocInt(0)
    private var indexOffsets: PointerBuffer = MemoryUtil.memCallocPointer(0)
    private var indexCounts: IntBuffer = MemoryUtil.memAllocInt(0)
    private var baseVertices: IntBuffer = MemoryUtil.memAllocInt(0)

    val isEmpty: Boolean
        get() = count == 0

    fun add(indexCount: Int, baseVertex: Int) {
        if (indexCount == 0) {
            return
        }

        if (count * 2 + 2 > commands.size) {
            commands = commands.copyOf(commands.size * 2)
        }

        commands[count * 2] = indexCount
        commands[count * 2 + 1] = baseVertex
        count++
    }

    /** Draws everything that was added and starts over. The vertex buffer and [QuadIndices] have to be bound. */
    fun draw(pass: RenderPass) {
        when {
            count == 0 -> return
            count > 1 && DrawMode.current == DrawMode.INTERLEAVED -> drawInterleaved(pass)
            count > 1 && DrawMode.current == DrawMode.SEPARATE -> drawSeparate(pass)
            // indirect draws would need a buffer on the graphics card for every selection
            else -> repeat(count) {
                pass.drawIndexed(commands[it * 2], 1, 0, commands[it * 2 + 1], 0)
            }
        }

        Vibrancy.drawCallsThisFrame++
        count = 0
    }

    private fun drawInterleaved(pass: RenderPass) {
        if (interleaved.capacity() < count * INTS_PER_DRAW) {
            MemoryUtil.memFree(interleaved)
            interleaved = MemoryUtil.memAllocInt(commands.size / 2 * INTS_PER_DRAW)
        }

        interleaved.clear()

        for (draw in 0 until count) {
            interleaved.put(0).put(commands[draw * 2]).put(commands[draw * 2 + 1])
        }

        interleaved.drawInterleaved(pass, count)
    }

    private fun drawSeparate(pass: RenderPass) {
        if (indexCounts.capacity() < count) {
            MemoryUtil.memFree(indexOffsets)
            MemoryUtil.memFree(indexCounts)
            MemoryUtil.memFree(baseVertices)
            indexOffsets = MemoryUtil.memCallocPointer(commands.size / 2)
            indexCounts = MemoryUtil.memAllocInt(commands.size / 2)
            baseVertices = MemoryUtil.memAllocInt(commands.size / 2)
        }

        for (draw in 0 until count) {
            indexCounts.put(draw, commands[draw * 2])
            baseVertices.put(draw, commands[draw * 2 + 1])
        }

        pass.multiDrawIndexed(indexOffsets, indexCounts, baseVertices, count)
    }
}

/** Draws [count] sets of first index, index count and base vertex from the start of this buffer. */
internal fun IntBuffer.drawInterleaved(pass: RenderPass, count: Int) {
    val most = RenderSystem.getDevice().deviceInfo.limits().maxMultiDrawDirectInterleavedDrawCount().coerceAtLeast(1)

    for (start in 0 until count step most) {
        val drawCount = minOf(most, count - start)
        limit(3 * (start + drawCount)).position(3 * start)
        pass.multiDrawIndexed(this, 1, 0, drawCount)
    }

    clear()
}
