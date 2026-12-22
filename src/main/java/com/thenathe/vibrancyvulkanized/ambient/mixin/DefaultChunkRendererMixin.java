package com.thenathe.vibrancyvulkanized.ambient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.thenathe.vibrancyvulkanized.ambient.AmbientTerrain;
import net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(DefaultChunkRenderer.class)
abstract class DefaultChunkRendererMixin {
    @WrapOperation(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/systems/RenderSystem;getCompiledPipeline(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lcom/mojang/renderpearl/api/pipeline/RenderPassLayout$Subpass;)Lcom/mojang/renderpearl/api/pipeline/CompiledRenderPipeline;"
            )
    )
    private CompiledRenderPipeline drawWithAmbientLight(
            RenderPipeline pipeline,
            RenderPassLayout.Subpass subpass,
            Operation<CompiledRenderPipeline> original,
            @Local(argsOnly = true) RenderPass pass
    ) {
        CompiledRenderPipeline replacement = AmbientTerrain.replace(pipeline, subpass);

        if (replacement == null) {
            return original.call(pipeline, subpass);
        }

        AmbientTerrain.bind(pass);
        return replacement;
    }
}
