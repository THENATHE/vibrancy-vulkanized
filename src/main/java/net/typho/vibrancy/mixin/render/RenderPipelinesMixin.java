package net.typho.vibrancy.mixin.render;

import net.minecraft.client.renderer.pipeline.RenderPipelines;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

@Mixin(RenderPipelines.class)
public class RenderPipelinesMixin {
    @ModifyConstant(
            method = "lambda$entity$0",
            constant = @Constant(stringValue = "PER_FACE_LIGHTING")
    )
    private static String removeFaceShading(String constant) {
        return "NO_CARDINAL_LIGHTING";
    }
}
