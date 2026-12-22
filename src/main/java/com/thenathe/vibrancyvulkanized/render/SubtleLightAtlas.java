package com.thenathe.vibrancyvulkanized.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.ARGB;
import net.typho.vibrancy.storage.SubtleLightSection;
import org.lwjgl.system.MemoryUtil;

/**
 * Holds the light grids of many sections in ordinary 2D textures, with how much the light flickers in the alpha channel, as
 * the game's rendering API has no 3D ones. A tile is one grid with its layers laid out in rows of {@link #LAYERS_PER_ROW}.
 */
public final class SubtleLightAtlas {
    private static final int SIZE = SubtleLightSection.SIZE;
    private static final int LAYERS_PER_ROW = 6;
    private static final int TILE_WIDTH = SIZE * LAYERS_PER_ROW;
    private static final int TILE_HEIGHT = SIZE * (SIZE / LAYERS_PER_ROW);
    private static final int PAGE_SIZE = 1024;
    private static final int COLUMNS = PAGE_SIZE / TILE_WIDTH;
    private static final int TILES_PER_PAGE = COLUMNS * (PAGE_SIZE / TILE_HEIGHT);

    private static final List<Page> pages = new ArrayList<>();

    private SubtleLightAtlas() {
    }

    public static int getPageCount() {
        return pages.size();
    }

    public static Tile allocate() {
        Page page = findPage();
        return new Tile(page, page.free.removeFirst());
    }

    private static Page findPage() {
        for (Page page : pages) {
            if (!page.free.isEmpty()) {
                return page;
            }
        }

        Page page = new Page();
        pages.add(page);
        return page;
    }

    public static void free(Tile tile) {
        tile.page.free.addFirst(tile.index);

        if (tile.page.free.size() == TILES_PER_PAGE) {
            pages.remove(tile.page);
            tile.page.close();
        }
    }

    public static void close() {
        pages.forEach(Page::close);
        pages.clear();
    }

    public static final class Page implements AutoCloseable {
        private final GpuTexture texture = RenderSystem.getDevice().createTexture(
                "Subtle light atlas",
                GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                GpuFormat.RGBA8_UNORM,
                PAGE_SIZE,
                PAGE_SIZE,
                1,
                1);
        private final GpuTextureView view = RenderSystem.getDevice().createTextureView(texture);
        /** The numbers of the tiles that nothing uses. */
        private final ArrayDeque<Integer> free = new ArrayDeque<>(TILES_PER_PAGE);

        private Page() {
            for (int index = 0; index < TILES_PER_PAGE; index++) {
                free.add(index);
            }
        }

        public GpuTextureView getView() {
            return view;
        }

        private void write(ByteBuffer data, Tile tile) {
            RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, data, 0, 0, tile.getX(), tile.getY(), TILE_WIDTH, TILE_HEIGHT);
        }

        @Override
        public void close() {
            view.close();
            texture.close();
        }
    }

    public static final class Tile {
        public final Page page;
        private final int index;

        private Tile(Page page, int index) {
            this.page = page;
            this.index = index;
        }

        public int getX() {
            return index % COLUMNS * TILE_WIDTH;
        }

        public int getY() {
            return index / COLUMNS * TILE_HEIGHT;
        }
    }

    /** The grid being filled at the moment, there is only ever one. */
    public static final class Grid {
        private static final ByteBuffer data = MemoryUtil.memCalloc(TILE_WIDTH * TILE_HEIGHT * 4);
        private static boolean isEmpty = true;

        private Grid() {
        }

        public static boolean isEmpty() {
            return isEmpty;
        }

        public static void clear() {
            MemoryUtil.memSet(data, 0);
            isEmpty = true;
        }

        /** Adds a light at a block that may be up to one outside of the grid. {@code flicker} goes from 0 to 1. */
        public static void add(int x, int y, int z, int color, float flicker) {
            for (int index = 0; index < SubtleLightFalloff.BLOCKS; index++) {
                int blockX = x + SubtleLightFalloff.offsetX(index);
                int blockY = y + SubtleLightFalloff.offsetY(index);
                int blockZ = z + SubtleLightFalloff.offsetZ(index);

                if (isInside(blockX) && isInside(blockY) && isInside(blockZ)) {
                    brighten(blockX, blockY, blockZ, color, SubtleLightFalloff.strengthAt(index), flicker);
                }
            }
        }

        private static boolean isInside(int coordinate) {
            return coordinate >= 0 && coordinate < SIZE;
        }

        private static void brighten(int x, int y, int z, int color, float strength, float flicker) {
            int texelX = z % LAYERS_PER_ROW * SIZE + x;
            int texelY = z / LAYERS_PER_ROW * SIZE + y;
            int index = (texelX + texelY * TILE_WIDTH) * 4;

            brighten(index, ARGB.red(color) * strength);
            brighten(index + 1, ARGB.green(color) * strength);
            brighten(index + 2, ARGB.blue(color) * strength);
            brighten(index + 3, flicker * 255);
            isEmpty = false;
        }

        // the brightest light counts, so that a floor full of them isn't many times as bright as a single one
        private static void brighten(int index, float value) {
            data.put(index, (byte) Math.max(data.get(index) & 0xFF, Math.round(value)));
        }

        public static void upload(Tile tile) {
            tile.page.write(data, tile);
        }
    }
}
