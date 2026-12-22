package com.thenathe.vibrancyvulkanized.rt;

import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.SectionBufferBuilder;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/**
 * One chunk section's quads in the form the acceleration structure is built from and the shader reads: opaque quads
 * first, so they can be built as geometry that needs no texture lookups and has no shading data.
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

    /** Half of the 1/15 block that packed positions are rounded to, and a little more. */
    private static final float MAX_OFFSET_ERROR = 0.04F;

    /** What the shader does when a ray meets the quad, the same numbers as in ray_query_term.glsl. */
    static final int KIND_CUTOUT = 1;
    static final int KIND_TRANSLUCENT = 2;

    final int opaqueQuads;
    final int otherQuads;
    /** Null if nobody asked for them. */
    @Nullable SectionSurfaces surfaces;
    /** Quads that bounced light goes past, null if they are with the others. */
    @Nullable SectionMesh plants;
    private long positions;
    private long shading;

    SectionMesh(int opaqueQuads, int otherQuads) {
        this.opaqueQuads = opaqueQuads;
        this.otherQuads = otherQuads;
        if (quads() > 0) {
            positions = MemoryUtil.nmemAllocChecked((long) quads() * POSITION_BYTES_PER_QUAD);
            shading = MemoryUtil.nmemAllocChecked((long) Math.max(otherQuads, 1) * SHADING_BYTES_PER_QUAD);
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
        if (plants != null) {
            plants.free();
        }
    }

    /**
     * {@code blocks} and the section's {@code origin} are where the quads were made from. Adds what it finds to {@code surfaces},
     * and then has {@link #plants} apart, as rays across a meadow would meet dozens of them.
     */
    static SectionMesh decode(Map<ChunkSectionLayer, MeshData> layers, BlockGetter blocks, BlockPos origin,
            @Nullable SurfaceReader surfaces) {
        OpaqueQuads opaque = new OpaqueQuads();
        read(layers.get(ChunkSectionLayer.SOLID), ChunkSectionLayer.SOLID, blocks, origin, surfaces, (quad, corners, uvs, tint) -> opaque.add(corners));
        List<float[]> joined = opaque.join();

        MeshData cutoutData = layers.get(ChunkSectionLayer.CUTOUT);
        int cutout = quadCount(cutoutData);
        int translucent = quadCount(layers.get(ChunkSectionLayer.TRANSLUCENT));
        BitSet plants = new BitSet();
        if (surfaces != null) {
            read(cutoutData, ChunkSectionLayer.CUTOUT, blocks, origin, null, (quad, corners, uvs, tint) -> plants.set(quad, !SectionSurfaces.canBeSurface(corners)));
            cutout -= plants.cardinality();
        }
        SectionMesh mesh = new SectionMesh(joined.size(), cutout + translucent);
        if (!plants.isEmpty()) {
            mesh.plants = new SectionMesh(0, plants.cardinality());
        }
        for (int quad = 0; quad < joined.size(); quad++) {
            mesh.writePosition(quad, joined.get(quad));
        }
        int[] plantsWritten = {0};
        read(cutoutData, ChunkSectionLayer.CUTOUT, blocks, origin, surfaces,
                (quad, corners, uvs, tint) -> {
                    if (plants.get(quad)) {
                        mesh.plants.writeOther(plantsWritten[0]++, corners, uvs, tint, KIND_CUTOUT);
                    } else {
                        mesh.writeOther(quad - plantsWritten[0], corners, uvs, tint, KIND_CUTOUT);
                    }
                });
        int firstTranslucent = cutout;
        read(layers.get(ChunkSectionLayer.TRANSLUCENT), ChunkSectionLayer.TRANSLUCENT, blocks, origin, null,
                (quad, corners, uvs, tint) -> mesh.writeOther(firstTranslucent + quad, corners, uvs, tint, KIND_TRANSLUCENT));
        return mesh;
    }

    /** Gets the same arrays every time. */
    private interface QuadReader {
        void accept(int quad, float[] corners, float[] uvs, int tint);
    }

    /** Gets the solid and cutout quads with the block they belong to, whose position is relative to the section. */
    interface SurfaceReader {
        void accept(BlockState state, int x, int y, int z, float[] corners, float[] uvs, int tint);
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
    private static void read(MeshData data, ChunkSectionLayer layer, BlockGetter blocks, BlockPos origin,
            @Nullable SurfaceReader surfaces, QuadReader reader) {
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
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int quad = 0; quad < quads; quad++) {
            long face = faces + (long) quad * faceSize;
            int packedPosition = MemoryUtil.memGetInt(face);
            float x = SectionBufferBuilder.unpackPositionChannel(packedPosition);
            float y = SectionBufferBuilder.unpackPositionChannel(packedPosition >> 8);
            float z = SectionBufferBuilder.unpackPositionChannel(packedPosition >> 16);

            // Plants are moved a little at random. The packed position rounds that to 1/15 block, but the terrain on screen
            // has it exactly, and would be in the shadow of its own copy here.
            pos.setWithOffset(origin, Math.round(x), Math.round(y), Math.round(z));
            BlockState state = blocks.getBlockState(pos);
            if (state.hasOffsetFunction()) {
                Vec3 offset = state.getOffset(pos);
                float exactX = Math.round(x) + (float) offset.x;
                float exactY = Math.round(y) + (float) offset.y;
                float exactZ = Math.round(z) + (float) offset.z;
                // water in the same block stays where it is
                if (Math.max(Math.abs(x - exactX), Math.max(Math.abs(y - exactY), Math.abs(z - exactZ))) < MAX_OFFSET_ERROR) {
                    x = exactX;
                    y = exactY;
                    z = exactZ;
                }
            }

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
            reader.accept(quad, corners, uvs, tint);
            if (surfaces != null) {
                surfaces.accept(state, pos.getX() - origin.getX(), pos.getY() - origin.getY(), pos.getZ() - origin.getZ(), corners, uvs, tint);
            }
        }
    }

    void writePosition(int quad, float[] corners) {
        long position = positions + (long) quad * POSITION_BYTES_PER_QUAD;
        for (int corner = 0; corner < 4; corner++) {
            for (int axis = 0; axis < 3; axis++) {
                int steps = Math.round((corners[corner * 3 + axis] - CENTRE) * 1024.0F);
                MemoryUtil.memPutShort(position + corner * BYTES_PER_CORNER + axis * 2L, (short) Math.clamp(steps, -32767, 32767));
            }
            MemoryUtil.memPutShort(position + corner * BYTES_PER_CORNER + 6L, (short) 0);
        }
    }

    /** {@code quad} counts from the first one that isn't opaque. */
    void writeOther(int quad, float[] corners, float[] uvs, int tint, int kind) {
        writePosition(opaqueQuads + quad, corners);
        long shade = shading + (long) quad * SHADING_BYTES_PER_QUAD;
        for (int corner = 0; corner < 4; corner++) {
            int u = Math.round(Math.clamp(uvs[corner * 2], 0.0F, 1.0F) * 65535.0F);
            int v = Math.round(Math.clamp(uvs[corner * 2 + 1], 0.0F, 1.0F) * 65535.0F);
            MemoryUtil.memPutInt(shade + corner * 4L, u | v << 16);
        }
        MemoryUtil.memPutInt(shade + 16, tint & 0xFFFFFF | kind << 24);
    }
}
