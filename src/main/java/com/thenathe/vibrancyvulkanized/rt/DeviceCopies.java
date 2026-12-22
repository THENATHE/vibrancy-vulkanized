package com.thenathe.vibrancyvulkanized.rt;

import java.util.function.LongConsumer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkCommandBuffer;

/** Fills buffers in the graphics card's own memory, which shaders read for every pixel. */
final class DeviceCopies {
    /** Usage of a buffer that is written here. */
    static final int TARGET = VK10.VK_BUFFER_USAGE_TRANSFER_DST_BIT;

    private DeviceCopies() {
    }

    /** Replaces all of {@code target} with what {@code fill} writes to the address it gets. Shaders of earlier frames still see the old contents. */
    static void write(VkCommandBuffer commands, DeviceMemory memory, DeviceMemory.Buffer target, LongConsumer fill) {
        DeviceMemory.Buffer source = memory.upload(target.size, VK10.VK_BUFFER_USAGE_TRANSFER_SRC_BIT | DeviceMemory.ADDRESSABLE);
        fill.accept(source.mapped);
        long shaders = AccelerationStructures.STAGE_VERTEX | AccelerationStructures.STAGE_FRAGMENT;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            AccelerationStructures.barrier(commands, stack, shaders, VK10.VK_ACCESS_SHADER_READ_BIT, AccelerationStructures.STAGE_COPY, VK10.VK_ACCESS_TRANSFER_WRITE_BIT);
            VK10.vkCmdCopyBuffer(commands, source.handle, target.handle, VkBufferCopy.calloc(1, stack).size(target.size));
            AccelerationStructures.barrier(commands, stack, AccelerationStructures.STAGE_COPY, VK10.VK_ACCESS_TRANSFER_WRITE_BIT, shaders, VK10.VK_ACCESS_SHADER_READ_BIT);
        }
        source.release();
    }
}
