package com.thenathe.vibrancyvulkanized.rt;

import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import java.nio.LongBuffer;
import java.util.HashSet;
import java.util.Set;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.util.vma.VmaAllocatorCreateInfo;
import org.lwjgl.util.vma.VmaVulkanFunctions;
import org.lwjgl.vulkan.KHRAccelerationStructure;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkBufferDeviceAddressInfo;

/**
 * Buffers with device addresses. The game's own allocator was created without support for them, so these come from a
 * second allocator on the same device.
 */
final class DeviceMemory {
    static final int ADDRESSABLE = VK12.VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT;
    static final int STRUCTURE = KHRAccelerationStructure.VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_STORAGE_BIT_KHR | ADDRESSABLE;
    static final int BUILD_INPUT = KHRAccelerationStructure.VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR | ADDRESSABLE;
    static final int STORAGE = VK10.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | ADDRESSABLE;

    /** Small, since the whole structure for a lit area is a few megabytes and the default is up to 256 MB at a time. */
    private static final long BLOCK_SIZE = 16L << 20;

    private final VulkanDevice device;
    private final long allocator;
    private final Set<Buffer> live = new HashSet<>();
    private long liveBytes;

    /** A buffer and its address; {@code mapped} is 0 for memory only the graphics card sees. */
    final class Buffer {
        final long handle;
        final long allocation;
        final long size;
        final long address;
        final long mapped;

        private Buffer(long handle, long allocation, long size, long address, long mapped) {
            this.handle = handle;
            this.allocation = allocation;
            this.size = size;
            this.address = address;
            this.mapped = mapped;
        }

        /** Frees the buffer once the graphics card has finished every frame that could still use it. */
        void release() {
            device.createCommandEncoder().queueForDestroy(() -> free(this));
        }
    }

    DeviceMemory(VulkanDevice device) {
        this.device = device;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var physicalDevice = device.vkDevice().getPhysicalDevice();
            VmaVulkanFunctions functions = VmaVulkanFunctions.calloc(stack).set(physicalDevice.getInstance(), device.vkDevice());
            VmaAllocatorCreateInfo info = VmaAllocatorCreateInfo.calloc(stack)
                    .flags(Vma.VMA_ALLOCATOR_CREATE_BUFFER_DEVICE_ADDRESS_BIT)
                    .instance(physicalDevice.getInstance())
                    .physicalDevice(physicalDevice)
                    .device(device.vkDevice())
                    .vulkanApiVersion(VK12.VK_API_VERSION_1_2)
                    .preferredLargeHeapBlockSize(BLOCK_SIZE)
                    .pVulkanFunctions(functions);
            PointerBuffer pointer = stack.callocPointer(1);
            check(Vma.vmaCreateAllocator(info, pointer), "create the ray tracing memory allocator");
            allocator = pointer.get(0);
        }
    }

    Buffer deviceLocal(long size, int usage) {
        return allocate(size, usage, false);
    }

    /** Written once by the processor through {@code mapped} and then read by the graphics card. */
    Buffer upload(long size, int usage) {
        return allocate(size, usage, true);
    }

    private Buffer allocate(long size, int usage, boolean mapped) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkBufferCreateInfo bufferInfo = VkBufferCreateInfo.calloc(stack).sType$Default()
                    .size(size).usage(usage).sharingMode(VK10.VK_SHARING_MODE_EXCLUSIVE);
            VmaAllocationCreateInfo allocationInfo = VmaAllocationCreateInfo.calloc(stack).usage(Vma.VMA_MEMORY_USAGE_AUTO);
            if (mapped) {
                allocationInfo.flags(Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT | Vma.VMA_ALLOCATION_CREATE_MAPPED_BIT)
                        .requiredFlags(VK10.VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
            }
            LongBuffer handle = stack.callocLong(1);
            PointerBuffer allocation = stack.callocPointer(1);
            VmaAllocationInfo result = VmaAllocationInfo.calloc(stack);
            check(Vma.vmaCreateBuffer(allocator, bufferInfo, allocationInfo, handle, allocation, result),
                    "allocate " + size + " bytes for ray tracing");
            long address = VK12.vkGetBufferDeviceAddress(device.vkDevice(),
                    VkBufferDeviceAddressInfo.calloc(stack).sType$Default().buffer(handle.get(0)));
            Buffer buffer = new Buffer(handle.get(0), allocation.get(0), size, address, mapped ? result.pMappedData() : 0L);
            live.add(buffer);
            liveBytes += size;
            return buffer;
        }
    }

    private void free(Buffer buffer) {
        if (live.remove(buffer)) {
            liveBytes -= buffer.size;
            Vma.vmaDestroyBuffer(allocator, buffer.handle, buffer.allocation);
        }
    }

    long liveBytes() {
        return liveBytes;
    }

    /**
     * Only once the graphics card has finished every frame that used the buffers. Releases still queued with the game do
     * nothing afterwards.
     */
    void close() {
        for (Buffer buffer : Set.copyOf(live)) {
            free(buffer);
        }
        Vma.vmaDestroyAllocator(allocator);
    }

    static void check(int result, String action) {
        if (result < 0) {
            throw new IllegalStateException("Could not " + action + ": Vulkan error " + result);
        }
    }
}
