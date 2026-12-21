package net.typho.vibrancy.mixin.collection;

import net.caffeinemc.mods.sodium.client.gpu.device.batch.MultiDrawBatch;
import net.caffeinemc.mods.sodium.client.gpu.device.context.DrawContext;
import net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.SharedQuadIndexBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(DefaultChunkRenderer.class)
public interface DefaultChunkRendererAccessor {
    @Invoker("addSharedIndexedDrawCommands")
    static void vibrancy$addSharedIndexedDrawCommands(MultiDrawBatch batch, long pMeshData, int mask) {
        throw new AssertionError();
    }

    @Accessor("drawContext")
    DrawContext vibrancy$drawContext();

    @Accessor("sharedIndexBuffer")
    SharedQuadIndexBuffer vibrancy$sharedIndexBuffer();
}
