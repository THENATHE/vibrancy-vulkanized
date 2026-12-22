package net.typho.vibrancy.mixin.light;

import com.thenathe.vibrancyvulkanized.render.VanillaLight;
import net.caffeinemc.mods.sodium.client.model.light.data.LightDataAccess;
import net.caffeinemc.mods.sodium.client.model.light.data.QuadLightData;
import net.caffeinemc.mods.sodium.client.model.light.smooth.SmoothLightPipeline;
import net.caffeinemc.mods.sodium.client.model.quad.ModelQuadView;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SmoothLightPipeline.class)
public class SmoothLightPipelineMixin {
    @Shadow
    @Final
    private LightDataAccess lightCache;

    @Inject(
            method = "calculate",
            at = @At("TAIL")
    )
    private void smoothLight(
            ModelQuadView quad,
            BlockPos pos,
            QuadLightData out,
            @Nullable Direction cullFace,
            Direction lightFace,
            @Nullable Direction shadeDirectionOverride,
            boolean enhanced,
            CallbackInfo ci
    ) {
        VanillaLight.smooth(lightCache, quad, pos, lightFace, out);
    }
}
