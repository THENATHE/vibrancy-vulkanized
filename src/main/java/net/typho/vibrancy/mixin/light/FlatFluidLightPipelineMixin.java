package net.typho.vibrancy.mixin.light;

import com.thenathe.vibrancyvulkanized.render.VanillaLight;
import net.caffeinemc.mods.sodium.client.model.light.data.LightDataAccess;
import net.caffeinemc.mods.sodium.client.model.light.data.QuadLightData;
import net.caffeinemc.mods.sodium.client.model.light.flat.FlatFluidLightPipeline;
import net.caffeinemc.mods.sodium.client.model.light.flat.FlatLightPipeline;
import net.caffeinemc.mods.sodium.client.model.quad.ModelQuadView;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FlatFluidLightPipeline.class)
public abstract class FlatFluidLightPipelineMixin extends FlatLightPipeline {
    private FlatFluidLightPipelineMixin(LightDataAccess lightCache) {
        super(lightCache);
    }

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
        VanillaLight.smoothFluid(lightCache, quad, pos, out);
    }
}
