package com.thenathe.vibrancyvulkanized.ambient.mixin;

import com.thenathe.vibrancyvulkanized.ambient.AmbientLight;
import net.minecraft.client.renderer.extract.LevelExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelExtractor.class)
abstract class LevelExtractorMixin {
    /** Changes to blocks and to light levels both end up here. */
    @Inject(method = "setSectionDirty(IIIZ)V", at = @At("HEAD"))
    private void onSectionChanged(int sectionX, int sectionY, int sectionZ, boolean playerChanged, CallbackInfo ci) {
        AmbientLight.sectionChanged(sectionX, sectionY, sectionZ);
    }
}
