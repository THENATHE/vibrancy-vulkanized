package com.thenathe.vibrancyvulkanized.rt;

import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import org.jspecify.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.KHRAccelerationStructure;
import org.lwjgl.vulkan.KHRSynchronization2;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkAccelerationStructureBuildGeometryInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildRangeInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildSizesInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureCreateInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureDeviceAddressInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureGeometryKHR;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCopyAccelerationStructureInfoKHR;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkMemoryBarrier2;
import org.lwjgl.vulkan.VkPhysicalDeviceAccelerationStructurePropertiesKHR;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties2;
import org.lwjgl.vulkan.VkQueryPoolCreateInfo;

/**
 * Records the acceleration structure work into the game's frame: one bottom-level structure per chunk section and one
 * top-level structure over the sections in use. Everything here runs on the render thread.
 */
final class AccelerationStructures {
    private static final int TRIANGLES_PER_QUAD = 2;
    private static final int INDICES_PER_QUAD = 6;
    private static final int INSTANCE_BYTES = 64;
    private static final int SECTION_ENTRY_BYTES = 16;
    private static final int BOTTOM_FLAGS = KHRAccelerationStructure.VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_TRACE_BIT_KHR
            | KHRAccelerationStructure.VK_BUILD_ACCELERATION_STRUCTURE_ALLOW_COMPACTION_BIT_KHR;

    private static final long STAGE_BUILD = KHRAccelerationStructure.VK_PIPELINE_STAGE_ACCELERATION_STRUCTURE_BUILD_BIT_KHR;
    static final long STAGE_COPY = VK10.VK_PIPELINE_STAGE_TRANSFER_BIT;
    static final long STAGE_VERTEX = VK10.VK_PIPELINE_STAGE_VERTEX_SHADER_BIT;
    static final long STAGE_FRAGMENT = VK10.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT;
    private static final long READ_STRUCTURE = KHRAccelerationStructure.VK_ACCESS_ACCELERATION_STRUCTURE_READ_BIT_KHR;
    private static final long WRITE_STRUCTURE = KHRAccelerationStructure.VK_ACCESS_ACCELERATION_STRUCTURE_WRITE_BIT_KHR;

    /** A bottom-level structure with the per-quad data the shader looks up in it. */
    final class Section {
        final int quads;
        final long builtSize;
        private Structure structure;
        private final DeviceMemory.Buffer shading;
        private long compactedSize;
        private boolean isFinalSize;
        private boolean released;

        private Section(SectionMesh mesh, Structure structure, DeviceMemory.Buffer shading) {
            this.quads = mesh.quads();
            this.builtSize = structure.buffer.size;
            this.structure = structure;
            this.shading = shading;
        }

        long structureBytes() {
            return structure.buffer.size;
        }

        long shadingBytes() {
            return shading.size;
        }

        /** Whether compaction is over for this one, also when it would have saved nothing. */
        boolean isFinalSize() {
            return isFinalSize;
        }

        void release() {
            if (!released) {
                released = true;
                structure.release();
                shading.release();
            }
        }
    }

    /** Which rays an instance can be hit by, compared with the mask each ray has. */
    static final int MASK_TERRAIN = 1;
    /** Terrain that bounced light goes past. */
    static final int MASK_PLANTS = 4;
    /** Not in use yet: for a structure of entity models beside the sections, see "Entities" in docs/RT-DESIGN.md. */
    static final int MASK_ENTITIES = 2;

    /** Where a section stands in the world, and the address of its {@link SectionSurfaces} or 0. */
    record Placement(Section section, BlockPos origin, long surfaces, int mask) {
    }

    private final class Structure {
        final long handle;
        final DeviceMemory.Buffer buffer;
        final long address;

        Structure(int type, long size) {
            buffer = memory.deviceLocal(size, DeviceMemory.STRUCTURE);
            try (MemoryStack stack = MemoryStack.stackPush()) {
                LongBuffer pointer = stack.callocLong(1);
                DeviceMemory.check(KHRAccelerationStructure.vkCreateAccelerationStructureKHR(device.vkDevice(),
                        VkAccelerationStructureCreateInfoKHR.calloc(stack).sType$Default().buffer(buffer.handle).size(size).type(type), null, pointer),
                        "create an acceleration structure");
                handle = pointer.get(0);
                address = KHRAccelerationStructure.vkGetAccelerationStructureDeviceAddressKHR(device.vkDevice(),
                        VkAccelerationStructureDeviceAddressInfoKHR.calloc(stack).sType$Default().accelerationStructure(handle));
            }
            live.add(this);
        }

        void release() {
            device.createCommandEncoder().queueForDestroy(this::destroy);
            buffer.release();
        }

        void destroy() {
            if (live.remove(this)) {
                KHRAccelerationStructure.vkDestroyAccelerationStructureKHR(device.vkDevice(), handle, null);
            }
        }
    }

    private final VulkanDevice device;
    private final DeviceMemory memory;
    private final Set<Structure> live = new HashSet<>();
    private final Set<Long> queryPools = new HashSet<>();
    private final long scratchAlignment;

    private DeviceMemory.@Nullable Buffer quadIndices;
    private int indexedQuads;
    private DeviceMemory.@Nullable Buffer scratch;
    private final List<Section> readyToCompact = new ArrayList<>();

    private @Nullable Structure scene;
    private int sceneCapacity;
    private DeviceMemory.@Nullable Buffer sectionTable;
    private DeviceMemory.@Nullable Buffer instances;

    AccelerationStructures(VulkanDevice device, DeviceMemory memory) {
        this.device = device;
        this.memory = memory;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var properties = VkPhysicalDeviceAccelerationStructurePropertiesKHR.calloc(stack).sType$Default();
            VK12.vkGetPhysicalDeviceProperties2(device.vkDevice().getPhysicalDevice(),
                    VkPhysicalDeviceProperties2.calloc(stack).sType$Default().pNext(properties));
            scratchAlignment = Math.max(properties.minAccelerationStructureScratchOffsetAlignment(), 1);
        }
    }

    /** Builds a structure for each mesh, all in one batch, and frees the meshes. Empty meshes give null. */
    List<@Nullable Section> build(VkCommandBuffer commands, List<SectionMesh> meshes) {
        try {
            return buildAll(commands, meshes);
        } finally {
            meshes.forEach(SectionMesh::free);
        }
    }

    private List<@Nullable Section> buildAll(VkCommandBuffer commands, List<SectionMesh> meshes) {
        List<@Nullable Section> sections = new ArrayList<>();
        List<Section> built = new ArrayList<>();
        List<SectionMesh> filled = new ArrayList<>();
        int quads = 0;
        int shadedQuads = 0;
        int largest = 0;
        for (SectionMesh mesh : meshes) {
            if (mesh.quads() > 0) {
                filled.add(mesh);
                quads += mesh.quads();
                shadedQuads += Math.max(mesh.otherQuads, 1);
                largest = Math.max(largest, Math.max(mesh.opaqueQuads, mesh.otherQuads));
            }
        }
        if (filled.isEmpty()) {
            meshes.forEach(mesh -> sections.add(null));
            return sections;
        }

        ensureQuadIndices(largest);
        DeviceMemory.Buffer positions = memory.upload((long) quads * SectionMesh.POSITION_BYTES_PER_QUAD, DeviceMemory.BUILD_INPUT);
        DeviceMemory.Buffer shading = memory.upload((long) shadedQuads * SectionMesh.SHADING_BYTES_PER_QUAD, VK10.VK_BUFFER_USAGE_TRANSFER_SRC_BIT | DeviceMemory.ADDRESSABLE);

        // Native memory rather than the small thread stack, as a batch has several structs per section.
        var infos = VkAccelerationStructureBuildGeometryInfoKHR.calloc(filled.size());
        List<VkAccelerationStructureGeometryKHR.Buffer> geometries = new ArrayList<>();
        List<VkAccelerationStructureBuildRangeInfoKHR.Buffer> ranges = new ArrayList<>();
        PointerBuffer rangePointers = MemoryUtil.memAllocPointer(filled.size());
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long scratchSize = 0;
            long[] scratchOffsets = new long[filled.size()];
            int firstQuad = 0;
            int firstShadedQuad = 0;
            for (int i = 0; i < filled.size(); i++) {
                SectionMesh mesh = filled.get(i);
                long positionOffset = (long) firstQuad * SectionMesh.POSITION_BYTES_PER_QUAD;
                long shadingOffset = (long) firstShadedQuad * SectionMesh.SHADING_BYTES_PER_QUAD;
                // a buffer can't be empty
                long shadingSize = (long) Math.max(mesh.otherQuads, 1) * SectionMesh.SHADING_BYTES_PER_QUAD;
                MemoryUtil.memCopy(mesh.positions(), positions.mapped + positionOffset, (long) mesh.quads() * SectionMesh.POSITION_BYTES_PER_QUAD);
                MemoryUtil.memCopy(mesh.shading(), shading.mapped + shadingOffset, shadingSize);

                // Always two geometries, the shader only sees the second.
                var geometry = VkAccelerationStructureGeometryKHR.calloc(2);
                describe(geometry.get(0), positions.address + positionOffset, mesh.opaqueQuads, KHRAccelerationStructure.VK_GEOMETRY_OPAQUE_BIT_KHR);
                describe(geometry.get(1), positions.address + positionOffset + (long) mesh.opaqueQuads * SectionMesh.POSITION_BYTES_PER_QUAD,
                        mesh.otherQuads, KHRAccelerationStructure.VK_GEOMETRY_NO_DUPLICATE_ANY_HIT_INVOCATION_BIT_KHR);
                geometries.add(geometry);
                var range = VkAccelerationStructureBuildRangeInfoKHR.calloc(2);
                range.get(0).primitiveCount(mesh.opaqueQuads * TRIANGLES_PER_QUAD);
                range.get(1).primitiveCount(mesh.otherQuads * TRIANGLES_PER_QUAD);
                ranges.add(range);
                rangePointers.put(i, range.address());

                VkAccelerationStructureBuildGeometryInfoKHR info = infos.get(i).sType$Default()
                        .type(KHRAccelerationStructure.VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR)
                        .flags(BOTTOM_FLAGS)
                        .mode(KHRAccelerationStructure.VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR)
                        .geometryCount(2)
                        .pGeometries(geometry);
                var sizes = VkAccelerationStructureBuildSizesInfoKHR.calloc(stack).sType$Default();
                KHRAccelerationStructure.vkGetAccelerationStructureBuildSizesKHR(device.vkDevice(),
                        KHRAccelerationStructure.VK_ACCELERATION_STRUCTURE_BUILD_TYPE_DEVICE_KHR, info,
                        stack.ints(mesh.opaqueQuads * TRIANGLES_PER_QUAD, mesh.otherQuads * TRIANGLES_PER_QUAD), sizes);
                scratchOffsets[i] = scratchSize;
                scratchSize += align(sizes.buildScratchSize(), scratchAlignment);

                Structure structure = new Structure(KHRAccelerationStructure.VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR, sizes.accelerationStructureSize());
                info.dstAccelerationStructure(structure.handle);
                DeviceMemory.Buffer kept = memory.deviceLocal(shadingSize, DeviceMemory.STORAGE | VK10.VK_BUFFER_USAGE_TRANSFER_DST_BIT);
                VK10.vkCmdCopyBuffer(commands, shading.handle, kept.handle, VkBufferCopy.calloc(1, stack).srcOffset(shadingOffset).size(shadingSize));
                built.add(new Section(mesh, structure, kept));
                firstQuad += mesh.quads();
                firstShadedQuad += Math.max(mesh.otherQuads, 1);
            }
            ensureScratch(scratchSize);
            for (int i = 0; i < filled.size(); i++) {
                infos.get(i).scratchData().deviceAddress(scratchAddress() + scratchOffsets[i]);
            }
            barrier(commands, stack, STAGE_BUILD, READ_STRUCTURE | WRITE_STRUCTURE, STAGE_BUILD, READ_STRUCTURE | WRITE_STRUCTURE);
            KHRAccelerationStructure.vkCmdBuildAccelerationStructuresKHR(commands, infos, rangePointers);
            barrier(commands, stack, STAGE_BUILD | STAGE_COPY, WRITE_STRUCTURE | VK10.VK_ACCESS_TRANSFER_WRITE_BIT,
                    STAGE_BUILD | STAGE_FRAGMENT, READ_STRUCTURE | VK10.VK_ACCESS_SHADER_READ_BIT);
            measureForCompaction(commands, stack, built);
        } finally {
            infos.free();
            geometries.forEach(VkAccelerationStructureGeometryKHR.Buffer::free);
            ranges.forEach(VkAccelerationStructureBuildRangeInfoKHR.Buffer::free);
            MemoryUtil.memFree(rangePointers);
        }
        positions.release();
        shading.release();

        int next = 0;
        for (SectionMesh mesh : meshes) {
            sections.add(mesh.quads() > 0 ? built.get(next++) : null);
        }
        return sections;
    }

    private void describe(VkAccelerationStructureGeometryKHR geometry, long positions, int quads, int flags) {
        geometry.sType$Default().geometryType(KHRAccelerationStructure.VK_GEOMETRY_TYPE_TRIANGLES_KHR).flags(flags);
        var triangles = geometry.geometry().triangles().sType$Default()
                .vertexFormat(VK10.VK_FORMAT_R16G16B16A16_SNORM)
                .vertexStride(SectionMesh.BYTES_PER_CORNER)
                .maxVertex(Math.max(quads * 4 - 1, 0))
                .indexType(VK10.VK_INDEX_TYPE_UINT32);
        triangles.vertexData().deviceAddress(positions);
        triangles.indexData().deviceAddress(quadIndices.address);
    }

    /** Every quad is the triangles (0, 1, 2) and (0, 2, 3) of its own four corners, so one index list serves every section. */
    private void ensureQuadIndices(int quads) {
        if (quads <= indexedQuads) {
            return;
        }
        if (quadIndices != null) {
            quadIndices.release();
        }
        indexedQuads = Math.max(8192, Integer.highestOneBit(quads) * 2);
        quadIndices = memory.upload((long) indexedQuads * INDICES_PER_QUAD * Integer.BYTES, DeviceMemory.BUILD_INPUT);
        int[] corners = {0, 1, 2, 0, 2, 3};
        for (int quad = 0; quad < indexedQuads; quad++) {
            for (int i = 0; i < INDICES_PER_QUAD; i++) {
                MemoryUtil.memPutInt(quadIndices.mapped + ((long) quad * INDICES_PER_QUAD + i) * Integer.BYTES, quad * 4 + corners[i]);
            }
        }
    }

    private void ensureScratch(long size) {
        if (scratch != null && scratch.size >= size + scratchAlignment) {
            return;
        }
        if (scratch != null) {
            scratch.release();
        }
        scratch = memory.deviceLocal(size + scratchAlignment, DeviceMemory.STORAGE);
    }

    private long scratchAddress() {
        return align(scratch.address, scratchAlignment);
    }

    /** Gives the build scratch space back once nothing has been built for a while. */
    void releaseScratch() {
        if (scratch != null) {
            scratch.release();
            scratch = null;
        }
    }

    // ---- compaction ---------------------------------------------------------------------------------------------

    private void measureForCompaction(VkCommandBuffer commands, MemoryStack stack, List<Section> sections) {
        LongBuffer pointer = stack.callocLong(1);
        DeviceMemory.check(VK10.vkCreateQueryPool(device.vkDevice(), VkQueryPoolCreateInfo.calloc(stack).sType$Default()
                .queryType(KHRAccelerationStructure.VK_QUERY_TYPE_ACCELERATION_STRUCTURE_COMPACTED_SIZE_KHR)
                .queryCount(sections.size()), null, pointer), "create a query pool");
        long pool = pointer.get(0);
        queryPools.add(pool);
        VK10.vkCmdResetQueryPool(commands, pool, 0, sections.size());
        LongBuffer handles = MemoryUtil.memAllocLong(sections.size());
        for (Section section : sections) {
            handles.put(section.structure.handle);
        }
        KHRAccelerationStructure.vkCmdWriteAccelerationStructuresPropertiesKHR(commands, handles.flip(),
                KHRAccelerationStructure.VK_QUERY_TYPE_ACCELERATION_STRUCTURE_COMPACTED_SIZE_KHR, pool, 0);
        MemoryUtil.memFree(handles);
        // The game runs this when the graphics card has finished the frame, so the sizes are there without waiting.
        device.createCommandEncoder().queueForDestroy(() -> readCompactedSizes(pool, sections));
    }

    private void readCompactedSizes(long pool, List<Section> sections) {
        if (!queryPools.remove(pool)) {
            return;
        }
        LongBuffer sizes = MemoryUtil.memAllocLong(sections.size());
        int result = VK10.vkGetQueryPoolResults(device.vkDevice(), pool, 0, sections.size(), sizes, Long.BYTES, VK10.VK_QUERY_RESULT_64_BIT);
        if (result == VK10.VK_SUCCESS) {
            for (int i = 0; i < sections.size(); i++) {
                sections.get(i).compactedSize = sizes.get(i);
                readyToCompact.add(sections.get(i));
            }
        }
        MemoryUtil.memFree(sizes);
        VK10.vkDestroyQueryPool(device.vkDevice(), pool, null);
    }

    /** Moves finished structures into buffers of their real size. True if any moved, as the scene then points at old addresses. */
    boolean compact(VkCommandBuffer commands) {
        boolean moved = false;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            for (Section section : readyToCompact) {
                section.isFinalSize = true;
                if (section.released || section.compactedSize <= 0 || section.compactedSize >= section.structure.buffer.size) {
                    continue;
                }
                Structure small = new Structure(KHRAccelerationStructure.VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR, section.compactedSize);
                KHRAccelerationStructure.vkCmdCopyAccelerationStructureKHR(commands, VkCopyAccelerationStructureInfoKHR.calloc(stack).sType$Default()
                        .src(section.structure.handle).dst(small.handle)
                        .mode(KHRAccelerationStructure.VK_COPY_ACCELERATION_STRUCTURE_MODE_COMPACT_KHR));
                section.structure.release();
                section.structure = small;
                moved = true;
            }
            readyToCompact.clear();
            if (moved) {
                barrier(commands, stack, STAGE_BUILD, WRITE_STRUCTURE, STAGE_BUILD | STAGE_FRAGMENT, READ_STRUCTURE);
            }
        }
        return moved;
    }

    boolean hasCompactionWaiting() {
        return !readyToCompact.isEmpty();
    }

    // ---- the scene ----------------------------------------------------------------------------------------------

    /** Rebuilds the top-level structure in place, with every position relative to {@code origin}. */
    void buildScene(VkCommandBuffer commands, Collection<Placement> placements, BlockPos origin) {
        int count = placements.size();
        if (sectionTable != null) {
            sectionTable.release();
            instances.release();
        }
        sectionTable = memory.upload((long) Math.max(count, 1) * SECTION_ENTRY_BYTES, DeviceMemory.STORAGE);
        instances = memory.upload((long) Math.max(count, 1) * INSTANCE_BYTES, DeviceMemory.BUILD_INPUT);
        int index = 0;
        for (Placement placement : placements) {
            Section section = placement.section();
            writeInstance(instances.mapped + (long) index * INSTANCE_BYTES, index, section.structure.address, placement.origin().subtract(origin), placement.mask());
            long entry = sectionTable.mapped + (long) index * SECTION_ENTRY_BYTES;
            MemoryUtil.memPutLong(entry, section.shading.address);
            MemoryUtil.memPutLong(entry + 8, placement.surfaces());
            index++;
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            var geometry = VkAccelerationStructureGeometryKHR.calloc(1, stack);
            geometry.sType$Default().geometryType(KHRAccelerationStructure.VK_GEOMETRY_TYPE_INSTANCES_KHR);
            geometry.geometry().instances().sType$Default().arrayOfPointers(false).data().deviceAddress(instances.address);
            var info = VkAccelerationStructureBuildGeometryInfoKHR.calloc(1, stack);
            info.sType$Default().type(KHRAccelerationStructure.VK_ACCELERATION_STRUCTURE_TYPE_TOP_LEVEL_KHR)
                    .flags(KHRAccelerationStructure.VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_TRACE_BIT_KHR)
                    .mode(KHRAccelerationStructure.VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR)
                    .geometryCount(1).pGeometries(geometry);

            int capacity = Math.max(sceneCapacity, Math.max(64, count + count / 2));
            var sizes = VkAccelerationStructureBuildSizesInfoKHR.calloc(stack).sType$Default();
            KHRAccelerationStructure.vkGetAccelerationStructureBuildSizesKHR(device.vkDevice(),
                    KHRAccelerationStructure.VK_ACCELERATION_STRUCTURE_BUILD_TYPE_DEVICE_KHR, info.get(0), stack.ints(capacity), sizes);
            if (scene == null || count > sceneCapacity) {
                if (scene != null) {
                    scene.release();
                }
                scene = new Structure(KHRAccelerationStructure.VK_ACCELERATION_STRUCTURE_TYPE_TOP_LEVEL_KHR, sizes.accelerationStructureSize());
                sceneCapacity = capacity;
            }
            ensureScratch(sizes.buildScratchSize());
            info.dstAccelerationStructure(scene.handle);
            info.scratchData().deviceAddress(scratchAddress());

            // The frame before may still be reading the scene that this build overwrites.
            barrier(commands, stack, STAGE_FRAGMENT | STAGE_BUILD, READ_STRUCTURE | WRITE_STRUCTURE, STAGE_BUILD, READ_STRUCTURE | WRITE_STRUCTURE);
            var range = VkAccelerationStructureBuildRangeInfoKHR.calloc(1, stack);
            range.primitiveCount(count);
            KHRAccelerationStructure.vkCmdBuildAccelerationStructuresKHR(commands, info, stack.pointers(range.address()));
            barrier(commands, stack, STAGE_BUILD, WRITE_STRUCTURE, STAGE_FRAGMENT, READ_STRUCTURE);
        }
    }

    /** One VkAccelerationStructureInstanceKHR: a 3x4 matrix, then index and mask, flags, and the structure's address. */
    static void writeInstance(long target, int index, long structureAddress, BlockPos offset, int mask) {
        for (int i = 0; i < 12; i++) {
            MemoryUtil.memPutFloat(target + i * 4L, 0.0F);
        }
        MemoryUtil.memPutFloat(target, SectionMesh.SCALE);
        MemoryUtil.memPutFloat(target + 12, offset.getX() + SectionMesh.CENTRE);
        MemoryUtil.memPutFloat(target + 20, SectionMesh.SCALE);
        MemoryUtil.memPutFloat(target + 28, offset.getY() + SectionMesh.CENTRE);
        MemoryUtil.memPutFloat(target + 40, SectionMesh.SCALE);
        MemoryUtil.memPutFloat(target + 44, offset.getZ() + SectionMesh.CENTRE);
        MemoryUtil.memPutInt(target + 48, index | mask << 24);
        // no flags: the side the game's quads are seen from already is the front
        MemoryUtil.memPutInt(target + 52, 0);
        MemoryUtil.memPutLong(target + 56, structureAddress);
    }

    long sceneAddress() {
        return scene == null ? 0L : scene.address;
    }

    long sectionTableAddress() {
        return sectionTable == null ? 0L : sectionTable.address;
    }

    long sceneBytes() {
        return scene == null ? 0L : scene.buffer.size;
    }

    static void barrier(VkCommandBuffer commands, MemoryStack stack, long fromStage, long fromAccess, long toStage, long toAccess) {
        var barrier = VkMemoryBarrier2.calloc(1, stack).sType$Default()
                .srcStageMask(fromStage).srcAccessMask(fromAccess).dstStageMask(toStage).dstAccessMask(toAccess);
        KHRSynchronization2.vkCmdPipelineBarrier2KHR(commands, VkDependencyInfo.calloc(stack).sType$Default().pMemoryBarriers(barrier));
    }

    /** Alignments are powers of two. A mask and not a division, as device addresses can have the top bit set and so be negative. */
    static long align(long value, long alignment) {
        return (value + alignment - 1) & -alignment;
    }

    /** Only once the graphics card has finished every frame that used the structures. */
    void close() {
        for (Structure structure : Set.copyOf(live)) {
            structure.destroy();
        }
        for (long pool : queryPools) {
            VK10.vkDestroyQueryPool(device.vkDevice(), pool, null);
        }
        queryPools.clear();
    }
}
