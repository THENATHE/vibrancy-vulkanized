package com.thenathe.vibrancyvulkanized.ambient

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.buffers.GpuBuffer
import com.mojang.renderpearl.api.textures.GpuTexture
import com.mojang.renderpearl.api.textures.GpuTextureView
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer

/**
 * The results on the graphics card. The game's rendering API has no 3D textures, so each section is a tile of a flat one,
 * see [AmbientTile]. A small table says which tile belongs to which section around the camera: sections have a fixed place
 * in it that depends only on where they are, so that nothing moves with the camera.
 */
class AmbientAtlas : AutoCloseable {
    companion object {
        private const val PAGE_SIZE = 2048
        private const val COLUMNS = PAGE_SIZE / AmbientTile.WIDTH
        const val TILES = COLUMNS * (PAGE_SIZE / AmbientTile.HEIGHT)

        /** Sections along x and z, and along y, before places in the table repeat. */
        const val TABLE_WIDTH = 16
        const val TABLE_HEIGHT = 12

        private const val UNIFORM_BYTES = 48

        fun tableIndex(x: Int, y: Int, z: Int) =
            (Math.floorMod(y, TABLE_HEIGHT) * TABLE_WIDTH + Math.floorMod(z, TABLE_WIDTH)) * TABLE_WIDTH + Math.floorMod(x, TABLE_WIDTH)
    }

    private class Page(label: String, width: Int, height: Int) : AutoCloseable {
        val texture: GpuTexture = RenderSystem.getDevice().createTexture(
            label,
            GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_TEXTURE_BINDING,
            GpuFormat.RGBA8_UNORM,
            width,
            height,
            1,
            1
        )
        val view: GpuTextureView = RenderSystem.getDevice().createTextureView(texture)

        override fun close() {
            view.close()
            texture.close()
        }
    }

    private val table = Page("Ambient light table", TABLE_WIDTH, TABLE_WIDTH * TABLE_HEIGHT)
    private val tableData: ByteBuffer = MemoryUtil.memCalloc(TABLE_WIDTH * TABLE_WIDTH * TABLE_HEIGHT * 4)
    private var isTableDirty = true
    private val tileData: ByteBuffer = MemoryUtil.memAlloc(AmbientTile.BYTES)
    private val uniformData: ByteBuffer = MemoryUtil.memAlloc(UNIFORM_BYTES)
    private val free = ArrayDeque((0 until TILES).toList())
    private var levelsPage: Page? = null
    private var bouncePage: Page? = null

    val uniforms: GpuBuffer = RenderSystem.getDevice().createBuffer(
        { "Ambient light" },
        GpuBuffer.USAGE_UNIFORM or GpuBuffer.USAGE_COPY_DST,
        UNIFORM_BYTES.toLong()
    )

    val tableView: GpuTextureView
        get() = table.view

    val levels: GpuTextureView?
        get() = levelsPage?.view

    val bounce: GpuTextureView?
        get() = bouncePage?.view

    val usedTiles: Int
        get() = TILES - free.size

    val bytes: Long
        get() = listOfNotNull(levelsPage, bouncePage).size * PAGE_SIZE.toLong() * PAGE_SIZE * 4

    /** Creates or frees the textures, whose contents are lost with them. */
    fun setUsed(levels: Boolean, bounce: Boolean) {
        if (levels != (levelsPage != null)) {
            levelsPage?.close()
            levelsPage = if (levels) Page("Ambient light levels", PAGE_SIZE, PAGE_SIZE) else null
        }

        if (bounce != (bouncePage != null)) {
            bouncePage?.close()
            bouncePage = if (bounce) Page("Ambient bounced light", PAGE_SIZE, PAGE_SIZE) else null
        }
    }

    /** Returns -1 if none is left. */
    fun allocate(): Int = free.removeFirstOrNull() ?: -1

    fun free(tile: Int) {
        free.addLast(tile)
    }

    fun writeLevels(tile: Int, data: ByteArray) {
        write(levelsPage ?: return, tile, data)
    }

    fun writeBounce(tile: Int, data: ByteArray) {
        write(bouncePage ?: return, tile, data)
    }

    private fun write(page: Page, tile: Int, data: ByteArray) {
        tileData.clear().put(data).flip()
        RenderSystem.getDevice().createCommandEncoder().writeToTexture(
            page.texture,
            tileData,
            0,
            0,
            tile % COLUMNS * AmbientTile.WIDTH,
            tile / COLUMNS * AmbientTile.HEIGHT,
            AmbientTile.WIDTH,
            AmbientTile.HEIGHT
        )
    }

    /** [strength] goes from 0, where the section looks as if it had no tile, to 1. */
    fun setEntry(index: Int, tile: Int, strength: Float) {
        tableData.put(index * 4, (tile.coerceAtLeast(0) % COLUMNS).toByte())
        tableData.put(index * 4 + 1, (tile.coerceAtLeast(0) / COLUMNS).toByte())
        tableData.put(index * 4 + 2, if (tile < 0) 0 else (strength * 255).toInt().toByte())
        isTableDirty = true
    }

    fun uploadTable() {
        if (isTableDirty) {
            RenderSystem.getDevice().createCommandEncoder()
                .writeToTexture(table.texture, tableData, 0, 0, 0, 0, TABLE_WIDTH, TABLE_WIDTH * TABLE_HEIGHT)
            isTableDirty = false
        }
    }

    /** Two vec4 and the [address] of the table for ray traced light, or 0. */
    fun writeUniforms(vararg values: Float, address: Long) {
        uniformData.clear()
        values.forEach { uniformData.putFloat(it) }
        uniformData.putInt(address.toInt()).putInt((address ushr 32).toInt()).putLong(0L)
        RenderSystem.getDevice().createCommandEncoder().writeToBuffer(uniforms.slice(), uniformData.flip())
    }

    override fun close() {
        setUsed(levels = false, bounce = false)
        table.close()
        uniforms.close()
        MemoryUtil.memFree(tableData)
        MemoryUtil.memFree(tileData)
        MemoryUtil.memFree(uniformData)
    }
}
