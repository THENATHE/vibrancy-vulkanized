package com.thenathe.vibrancyvulkanized.ambient;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import java.nio.ByteBuffer;
import org.lwjgl.system.MemoryUtil;

/**
 * The results on the graphics card. The game's rendering API has no 3D textures, so each section is a tile of a flat one,
 * see {@link AmbientTile}. A small table says which tile belongs to which section around the camera: sections have a fixed
 * place in it that depends only on where they are, so that nothing moves with the camera.
 */
final class AmbientAtlas implements AutoCloseable {
    private static final int PAGE_SIZE = 2048;
    private static final int COLUMNS = PAGE_SIZE / AmbientTile.WIDTH;
    static final int TILES = COLUMNS * (PAGE_SIZE / AmbientTile.HEIGHT);

    /** Sections along x and z, and along y, before places in the table repeat. */
    static final int TABLE_WIDTH = 16;
    static final int TABLE_HEIGHT = 12;

    private static final int UNIFORM_BYTES = 48;

    private static final class Page implements AutoCloseable {
        final GpuTexture texture;
        final GpuTextureView view;

        Page(String label, int width, int height) {
            texture = RenderSystem.getDevice().createTexture(
                    label,
                    GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                    GpuFormat.RGBA8_UNORM,
                    width,
                    height,
                    1,
                    1
            );
            view = RenderSystem.getDevice().createTextureView(texture);
        }

        @Override
        public void close() {
            view.close();
            texture.close();
        }
    }

    private final Page table = new Page("Ambient light table", TABLE_WIDTH, TABLE_WIDTH * TABLE_HEIGHT);
    private final ByteBuffer tableData = MemoryUtil.memCalloc(TABLE_WIDTH * TABLE_WIDTH * TABLE_HEIGHT * 4);
    private boolean isTableDirty = true;
    private final ByteBuffer tileData = MemoryUtil.memAlloc(AmbientTile.BYTES);
    private final ByteBuffer uniformData = MemoryUtil.memAlloc(UNIFORM_BYTES);
    private final IntArrayFIFOQueue freeTiles = new IntArrayFIFOQueue(TILES);
    // null while they aren't used
    private Page levels;
    private Page bounce;

    private final GpuBuffer uniforms = RenderSystem.getDevice().createBuffer(
            () -> "Ambient light",
            GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST,
            UNIFORM_BYTES
    );

    AmbientAtlas() {
        for (int tile = 0; tile < TILES; tile++) {
            freeTiles.enqueue(tile);
        }
    }

    static int tableIndex(int x, int y, int z) {
        return (Math.floorMod(y, TABLE_HEIGHT) * TABLE_WIDTH + Math.floorMod(z, TABLE_WIDTH)) * TABLE_WIDTH + Math.floorMod(x, TABLE_WIDTH);
    }

    GpuBuffer uniforms() {
        return uniforms;
    }

    GpuTextureView tableView() {
        return table.view;
    }

    GpuTextureView levelsView() {
        return levels == null ? null : levels.view;
    }

    GpuTextureView bounceView() {
        return bounce == null ? null : bounce.view;
    }

    int usedTiles() {
        return TILES - freeTiles.size();
    }

    long bytes() {
        int pages = (levels == null ? 0 : 1) + (bounce == null ? 0 : 1);
        return (long) pages * PAGE_SIZE * PAGE_SIZE * 4;
    }

    /** Creates or frees the textures, whose contents are lost with them. */
    void setUsed(boolean usesLevels, boolean usesBounce) {
        if (usesLevels != (levels != null)) {
            levels = replace(levels, "Ambient light levels");
        }

        if (usesBounce != (bounce != null)) {
            bounce = replace(bounce, "Ambient bounced light");
        }
    }

    /** Frees {@code page}, or creates it if there is none. */
    private static Page replace(Page page, String label) {
        if (page == null) {
            return new Page(label, PAGE_SIZE, PAGE_SIZE);
        }

        page.close();
        return null;
    }

    /** Returns -1 if none is left. */
    int allocate() {
        return freeTiles.isEmpty() ? -1 : freeTiles.dequeueInt();
    }

    void free(int tile) {
        freeTiles.enqueue(tile);
    }

    void writeLevels(int tile, byte[] data) {
        write(levels, tile, data);
    }

    void writeBounce(int tile, byte[] data) {
        write(bounce, tile, data);
    }

    private void write(Page page, int tile, byte[] data) {
        if (page == null) {
            return;
        }

        tileData.clear().put(data).flip();
        RenderSystem.getDevice().createCommandEncoder().writeToTexture(
                page.texture,
                tileData,
                0,
                0,
                tile % COLUMNS * AmbientTile.WIDTH,
                tile / COLUMNS * AmbientTile.HEIGHT,
                AmbientTile.WIDTH,
                AmbientTile.HEIGHT
        );
    }

    /** {@code strength} goes from 0, where the section looks as if it had no tile, to 1. A {@code tile} of -1 stands for none. */
    void setEntry(int index, int tile, float strength) {
        int place = Math.max(tile, 0);
        tableData.put(index * 4, (byte) (place % COLUMNS));
        tableData.put(index * 4 + 1, (byte) (place / COLUMNS));
        tableData.put(index * 4 + 2, tile < 0 ? 0 : (byte) (int) (strength * 255));
        isTableDirty = true;
    }

    void uploadTable() {
        if (isTableDirty) {
            RenderSystem.getDevice().createCommandEncoder()
                    .writeToTexture(table.texture, tableData, 0, 0, 0, 0, TABLE_WIDTH, TABLE_WIDTH * TABLE_HEIGHT);
            isTableDirty = false;
        }
    }

    /** Takes the address of the table for ray traced light, or 0, and the values of two vec4. */
    void writeUniforms(long address, float... values) {
        uniformData.clear();

        for (float value : values) {
            uniformData.putFloat(value);
        }

        uniformData.putInt((int) address).putInt((int) (address >>> 32)).putLong(0L);
        RenderSystem.getDevice().createCommandEncoder().writeToBuffer(uniforms.slice(), uniformData.flip());
    }

    @Override
    public void close() {
        setUsed(false, false);
        table.close();
        uniforms.close();
        MemoryUtil.memFree(tableData);
        MemoryUtil.memFree(tileData);
        MemoryUtil.memFree(uniformData);
    }
}
