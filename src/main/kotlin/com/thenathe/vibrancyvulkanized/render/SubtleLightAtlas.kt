package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.textures.GpuTexture
import com.mojang.renderpearl.api.textures.GpuTextureView
import net.minecraft.util.ARGB
import net.typho.vibrancy.storage.SubtleLightSection
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Holds the light grids of many sections in ordinary 2D textures, with how much the light flickers in the alpha channel, as the game's rendering API has no 3D ones. A tile is
 * one grid with its layers laid out in rows of [LAYERS_PER_ROW].
 */
object SubtleLightAtlas {
    private const val SIZE = SubtleLightSection.SIZE
    private const val LAYERS_PER_ROW = 6
    private const val TILE_WIDTH = SIZE * LAYERS_PER_ROW
    private const val TILE_HEIGHT = SIZE * (SIZE / LAYERS_PER_ROW)
    private const val PAGE_SIZE = 1024
    private const val COLUMNS = PAGE_SIZE / TILE_WIDTH
    private const val TILES_PER_PAGE = COLUMNS * (PAGE_SIZE / TILE_HEIGHT)

    private val pages = mutableListOf<Page>()

    val pageCount: Int
        get() = pages.size

    class Page internal constructor() : AutoCloseable {
        private val texture: GpuTexture = RenderSystem.getDevice().createTexture(
            "Subtle light atlas",
            GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_TEXTURE_BINDING,
            GpuFormat.RGBA8_UNORM,
            PAGE_SIZE,
            PAGE_SIZE,
            1,
            1
        )
        val view: GpuTextureView = RenderSystem.getDevice().createTextureView(texture)
        internal val free = ArrayDeque((0 until TILES_PER_PAGE).toList())

        internal fun write(data: ByteBuffer, tile: Tile) {
            RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, data, 0, 0, tile.x, tile.y, TILE_WIDTH, TILE_HEIGHT)
        }

        override fun close() {
            view.close()
            texture.close()
        }
    }

    class Tile internal constructor(
        @JvmField
        val page: Page,
        internal val index: Int
    ) {
        val x: Int
            get() = index % COLUMNS * TILE_WIDTH
        val y: Int
            get() = index / COLUMNS * TILE_HEIGHT
    }

    fun allocate(): Tile {
        val page = pages.firstOrNull { it.free.isNotEmpty() } ?: Page().also { pages.add(it) }
        return Tile(page, page.free.removeFirst())
    }

    fun free(tile: Tile) {
        tile.page.free.addFirst(tile.index)

        if (tile.page.free.size == TILES_PER_PAGE) {
            pages.remove(tile.page)
            tile.page.close()
        }
    }

    fun close() {
        pages.forEach { it.close() }
        pages.clear()
    }

    /** The grid being filled at the moment, there is only ever one. */
    object Grid {
        private val data: ByteBuffer = MemoryUtil.memCalloc(TILE_WIDTH * TILE_HEIGHT * 4)

        var isEmpty = true
            private set

        fun clear() {
            MemoryUtil.memSet(data, 0)
            isEmpty = true
        }

        /** Adds a light at a block that may be up to one outside of the grid. [flicker] goes from 0 to 1. */
        fun add(x: Int, y: Int, z: Int, color: Int, flicker: Float) {
            SubtleLightFalloff.forEachBlock { offsetX, offsetY, offsetZ, strength ->
                if (x + offsetX in 0 until SIZE && y + offsetY in 0 until SIZE && z + offsetZ in 0 until SIZE) {
                    brighten(x + offsetX, y + offsetY, z + offsetZ, color, strength, flicker)
                }
            }
        }

        private fun brighten(x: Int, y: Int, z: Int, color: Int, strength: Float, flicker: Float) {
            val texelX = z % LAYERS_PER_ROW * SIZE + x
            val texelY = z / LAYERS_PER_ROW * SIZE + y
            val index = (texelX + texelY * TILE_WIDTH) * 4

            brighten(index, ARGB.red(color) * strength)
            brighten(index + 1, ARGB.green(color) * strength)
            brighten(index + 2, ARGB.blue(color) * strength)
            brighten(index + 3, flicker * 255)
            isEmpty = false
        }

        // the brightest light counts, so that a floor full of them isn't many times as bright as a single one
        private fun brighten(index: Int, value: Float) {
            data.put(index, max(data.get(index).toInt() and 0xFF, value.roundToInt()).toByte())
        }

        fun upload(tile: Tile) = tile.page.write(data, tile)
    }
}
