package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.buffers.GpuBuffer
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology
import net.caffeinemc.mods.sodium.client.gpu.device.batch.MultiDrawBatch
import net.caffeinemc.mods.sodium.client.gpu.device.context.DrawContext
import net.typho.vibrancy.Vibrancy
import net.typho.vibrancy.mixin.collection.DefaultChunkRendererAccessor
import org.lwjgl.PointerBuffer
import org.lwjgl.system.MemoryUtil
import java.nio.IntBuffer

/**
 * A fixed set of terrain draws from one region, using the game's shared quad indices. Has to be created and closed outside
 * of render passes.
 */
class DrawList private constructor(commands: IntArray, private val count: Int) : AutoCloseable {
    private val mode = DrawMode.current
    private var interleaved: IntBuffer? = null
    private var indexOffsets: PointerBuffer? = null
    private var indexCounts: IntBuffer? = null
    private var baseVertices: IntBuffer? = null
    private var indirect: GpuBuffer? = null

    init {
        when (mode) {
            DrawMode.SEPARATE -> {
                indexOffsets = MemoryUtil.memCallocPointer(count)
                indexCounts = MemoryUtil.memAllocInt(count)
                baseVertices = MemoryUtil.memAllocInt(count)

                repeat(count) {
                    indexCounts!!.put(it, commands[it * 2])
                    baseVertices!!.put(it, commands[it * 2 + 1])
                }
            }
            DrawMode.INTERLEAVED, DrawMode.SINGLE -> {
                interleaved = MemoryUtil.memAllocInt(count * 3)

                repeat(count) {
                    interleaved!!.put(it * 3, 0)
                    interleaved!!.put(it * 3 + 1, commands[it * 2])
                    interleaved!!.put(it * 3 + 2, commands[it * 2 + 1])
                }
            }
            DrawMode.INDIRECT -> {
                val data = MemoryUtil.memAlloc(count * RenderPass.INDIRECT_INDEXED_DRAW_SIZE)

                try {
                    repeat(count) {
                        data.putInt(commands[it * 2])
                        data.putInt(1) // instances
                        data.putInt(0) // first index
                        data.putInt(commands[it * 2 + 1])
                        data.putInt(0) // first instance
                    }

                    data.flip()
                    indirect = RenderSystem.getDevice().createBuffer({ "Vibrancy terrain draws" }, GpuBuffer.USAGE_INDIRECT_PARAMETERS or GpuBuffer.USAGE_COPY_DST, data)
                } finally {
                    MemoryUtil.memFree(data)
                }
            }
        }
    }

    /** The region's vertex buffer and [QuadIndices] have to be bound. */
    fun draw(pass: RenderPass) {
        when (mode) {
            DrawMode.SEPARATE -> pass.multiDrawIndexed(indexOffsets!!, indexCounts!!, baseVertices!!, count)
            DrawMode.INTERLEAVED -> {
                val limit = RenderSystem.getDevice().deviceInfo.limits().maxMultiDrawDirectInterleavedDrawCount().coerceAtLeast(1)

                for (start in 0 until count step limit) {
                    val drawCount = minOf(limit, count - start)
                    pass.multiDrawIndexed(interleaved!!.slice(start * 3, drawCount * 3), 1, 0, drawCount)
                }
            }
            DrawMode.INDIRECT -> {
                val limit = RenderSystem.getDevice().deviceInfo.limits().maxDrawIndirectDrawCount().coerceAtLeast(1)

                for (start in 0 until count step limit) {
                    val drawCount = minOf(limit, count - start)
                    val size = RenderPass.INDIRECT_INDEXED_DRAW_SIZE.toLong()
                    pass.drawIndexedIndirect(indirect!!.slice(start * size, drawCount * size), drawCount)
                }
            }
            DrawMode.SINGLE -> repeat(count) {
                pass.drawIndexed(interleaved!!.get(it * 3 + 1), 1, 0, interleaved!!.get(it * 3 + 2), 0)
            }
        }

        Vibrancy.drawCallsThisFrame++
    }

    override fun close() {
        MemoryUtil.memFree(interleaved)
        MemoryUtil.memFree(indexOffsets)
        MemoryUtil.memFree(indexCounts)
        MemoryUtil.memFree(baseVertices)
        indirect?.close()
    }

    /** Receives the draws Sodium generates from its own section data. */
    object Builder : MultiDrawBatch() {
        private var commands = IntArray(512)

        fun add(pMeshData: Long, facings: Int) {
            DefaultChunkRendererAccessor.`vibrancy$addSharedIndexedDrawCommands`(this, pMeshData, facings)
        }

        /** Returns null when nothing was added, and starts over either way. */
        fun build(): DrawList? {
            val list = if (isEmpty) null else {
                QuadIndices.require(maxElementCount)
                DrawList(commands, size)
            }

            clear()
            return list
        }

        // elementOffset only means something for indices from the region's own index buffer
        override fun put(index: Int, elementCount: Int, baseVertex: Int, elementOffset: Long) {
            if (index * 2 + 2 > commands.size) {
                commands = commands.copyOf(commands.size * 2)
            }

            commands[index * 2] = elementCount
            commands[index * 2 + 1] = baseVertex
            updateMaxElementCount(elementCount)
        }

        override fun draw(context: DrawContext) = throw UnsupportedOperationException()

        override fun delete() {
        }
    }
}

/** The game's shared index buffer for quads. Growing it replaces the buffer, so that has to happen before a pass uses it. */
object QuadIndices {
    private var capacity = 6

    fun require(indexCount: Int) {
        capacity = maxOf(capacity, indexCount)
    }

    /** Call after everything has been collected and before the first render pass. */
    fun upload() {
        RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).getBuffer(capacity)
    }

    fun bind(pass: RenderPass) {
        val indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS)
        pass.setIndexBuffer(indices.getBuffer(), indices.type())
    }
}
