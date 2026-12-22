package net.typho.vibrancy.mixin.render;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.blaze3d.pipeline.PipelineCache;
import com.thenathe.vibrancyvulkanized.render.EntityFaceShading;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.stream.Stream;

@Mixin(RenderPipelines.class)
public class RenderPipelinesMixin {
    @ModifyReturnValue(
            method = "dynamicPipelinesToPrecompile",
            at = @At("RETURN")
    )
    private static Stream<PipelineCache.Key> addUnshadedPipelines(Stream<PipelineCache.Key> original) {
        return EntityFaceShading.addUnshaded(original);
    }
}
