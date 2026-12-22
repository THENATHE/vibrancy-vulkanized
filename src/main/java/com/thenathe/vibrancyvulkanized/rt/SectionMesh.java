package com.thenathe.vibrancyvulkanized.rt;

import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.SectionBufferBuilder;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import org.lwjgl.system.MemoryUtil;

/**
 * One chunk section's quads in the form the acceleration structure is built from and the shader reads: opaque quads
 * first, so they can be built as geometry that needs no texture lookups.
 *
 * <p>Corners are 16-bit normalised integers, the smallest format every ray tracing device accepts, in steps of 1/1024
 * block around the section's centre. Sixteenths of a block are therefore exact and neighbouring sections meet without gaps.
 */
final class SectionMesh {
    static final int BYTES_PER_CORNER = 8;
    static final int POSITION_BYTES_PER_QUAD = 4 * BYTES_PER_CORNER;
    static final int SHADING_BYTES_PER_QUAD = 20;
    /** Middle of a section, which its corners are relative to. */
    static final float CENTRE = 8.0F;
    /** Turns a normalised coordinate back into blocks. */
    static final float SCALE = 32767.0F / 1024.0F;

    /** What the shader does when a ray meets the quad, the same numbers as in ray_query_term.glsl. */
    static final int KIND_OPAQUE = 0;
    static final int KIND_CUTOUT = 1;
    static final int KIND_TRANSLUCENT = 2;
    static final int KIND_WATER = 3;

    final int opaqueQuads;
    final int otherQuads;
    private long positions;
    private long shading;

    /** Part of the block atlas, to tell water from the other translucent quads in a section. */
    record AtlasArea(float minU, float minV, float maxU, float maxV) {
        boolean contains(float u, float v) {
            return minU <= u && u <= maxU && minV <= v && v <= maxV;
        }
    }

    SectionMesh(int opaqueQuads, int otherQuads) {
        this.opaqueQuads = opaqueQuads;
        this.otherQuads = otherQuads;
        if (quads() > 0) {
            positions = MemoryUtil.nmemAllocChecked((long) quads() * POSITION_BYTES_PER_QUAD);
            shading = MemoryUtil.nmemAllocChecked((long) quads() * SHADING_BYTES_PER_QUAD);
        }
    }

    int quads() {
        return opaqueQuads + otherQuads;
    }

    long positions() {
        return positions;
    }

    long shading() {
        return shading;
    }

    void free() {
        MemoryUtil.nmemFree(positions);
        MemoryUtil.nmemFree(shading);
        positions = 0;
        shading = 0;
    }

    static SectionMesh decode(Map<ChunkSectionLayer, MeshData> layers, List<AtlasArea> water) {
        int opaque = quadCount(layers.get(ChunkSectionLayer.SOLID));
        int cutout = quadCount(layers.get(ChunkSectionLayer.CUTOUT));
        int translucent = quadCount(layers.get(ChunkSectionLayer.TRANSLUCENT));
        SectionMesh mesh = new SectionMesh(opaque, cutout + translucent);
        mesh.append(layers.get(ChunkSectionLayer.SOLID), ChunkSectionLayer.SOLID, KIND_OPAQUE, 0, water);
        mesh.append(layers.get(ChunkSectionLayer.CUTOUT), ChunkSectionLayer.CUTOUT, KIND_CUTOUT, opaque, water);
        mesh.append(layers.get(ChunkSectionLayer.TRANSLUCENT), ChunkSectionLayer.TRANSLUCENT, KIND_TRANSLUCENT, opaque + cutout, water);
        return mesh;
    }

    static SectionMesh empty() {
        return new SectionMesh(0, 0);
    }

    private static int quadCount(MeshData data) {
        return data == null ? 0 : data.drawState().vertexCount() / 4;
    }

    /**
     * Reads the game's terrain format: one record per face (position in the section, colour, light, model quad index)
     * followed by the model quads those records share. {@code MeshData.decodeQuadCentroidsFromPerFaceData} is the
     * game's own reader of the same data.
     */
    private void append(MeshData data, ChunkSectionLayer layer, int kind, int firstQuad, List<AtlasArea> water) {
        if (data == null) {
            return;
        }
        int quads = quadCount(data);
        int faceSize = layer.vertexBufferFaceSize();
        int modelQuadSize = layer.vertexBufferBakedFaceSize();
        long faces = MemoryUtil.memAddress(data.vertexBuffer());
        long modelQuads = faces + (long) quads * faceSize;
        float[] corners = new float[12];
        float[] uvs = new float[8];
        for (int quad = 0; quad < quads; quad++) {
            long face = faces + (long) quad * faceSize;
            int packedPosition = MemoryUtil.memGetInt(face);
            float x = SectionBufferBuilder.unpackPositionChannel(packedPosition);
            float y = SectionBufferBuilder.unpackPositionChannel(packedPosition >> 8);
            float z = SectionBufferBuilder.unpackPositionChannel(packedPosition >> 16);
            int tint = MemoryUtil.memGetInt(face + 4) >>> 8;
            long modelQuad = modelQuads + (long) MemoryUtil.memGetInt(face + 20) * modelQuadSize;
            for (int corner = 0; corner < 4; corner++) {
                long vertex = modelQuad + (long) corner * (modelQuadSize / 4);
                corners[corner * 3] = x + MemoryUtil.memGetFloat(vertex);
                corners[corner * 3 + 1] = y + MemoryUtil.memGetFloat(vertex + 4);
                corners[corner * 3 + 2] = z + MemoryUtil.memGetFloat(vertex + 8);
                uvs[corner * 2] = MemoryUtil.memGetFloat(vertex + 12);
                uvs[corner * 2 + 1] = MemoryUtil.memGetFloat(vertex + 16);
            }
            write(firstQuad + quad, corners, uvs, tint, kind == KIND_TRANSLUCENT && isWater(uvs, water) ? KIND_WATER : kind);
        }
    }

    /** By the middle of the quad's texture, as its corners can lie on the border to another sprite. */
    static boolean isWater(float[] uvs, List<AtlasArea> water) {
        float u = (uvs[0] + uvs[2] + uvs[4] + uvs[6]) / 4.0F;
        float v = (uvs[1] + uvs[3] + uvs[5] + uvs[7]) / 4.0F;
        for (AtlasArea area : water) {
            if (area.contains(u, v)) {
                return true;
            }
        }
        return false;
    }

    void write(int quad, float[] corners, float[] uvs, int tint, int kind) {
        long position = positions + (long) quad * POSITION_BYTES_PER_QUAD;
        long shade = shading + (long) quad * SHADING_BYTES_PER_QUAD;
        for (int corner = 0; corner < 4; corner++) {
            for (int axis = 0; axis < 3; axis++) {
                int steps = Math.round((corners[corner * 3 + axis] - CENTRE) * 1024.0F);
                MemoryUtil.memPutShort(position + corner * BYTES_PER_CORNER + axis * 2L, (short) Math.clamp(steps, -32767, 32767));
            }
            MemoryUtil.memPutShort(position + corner * BYTES_PER_CORNER + 6L, (short) 0);
            int u = Math.round(Math.clamp(uvs[corner * 2], 0.0F, 1.0F) * 65535.0F);
            int v = Math.round(Math.clamp(uvs[corner * 2 + 1], 0.0F, 1.0F) * 65535.0F);
            MemoryUtil.memPutInt(shade + corner * 4L, u | v << 16);
        }
        MemoryUtil.memPutInt(shade + 16, tint & 0xFFFFFF | kind << 24);
    }
}
