package com.thenathe.vibrancyvulkanized.ambient.mixin;

import com.thenathe.vibrancyvulkanized.ambient.AmbientLight;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BlockEntityRenderState.class)
abstract class BlockEntityRenderStateMixin {
    @Shadow
    public int lightCoords;

    @Inject(method = "extractBase", at = @At("TAIL"))
    private static void addAmbientLight(BlockEntity blockEntity, BlockEntityRenderState state, ModelFeatureRenderer.CrumblingOverlay breakProgress, CallbackInfo ci) {
        if (blockEntity.getLevel() != null) {
            BlockPos pos = blockEntity.getBlockPos();
            state.lightCoords = AmbientLight.lightCoords(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, state.lightCoords);
        }
    }
}
