package com.thenathe.vibrancyvulkanized.ambient.mixin;

import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.thenathe.vibrancyvulkanized.ambient.AmbientTerrain;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ShaderManager.Configs.class)
abstract class ShaderConfigsMixin {
    @Shadow
    public abstract String getShader(Identifier id, ShaderType type);

    @Inject(method = "getShader", at = @At("HEAD"), cancellable = true)
    private void addAmbientLight(Identifier id, ShaderType type, CallbackInfoReturnable<String> cir) {
        String source = AmbientTerrain.source(id, type, this::getShader);

        if (source != null) {
            cir.setReturnValue(source);
        }
    }
}
