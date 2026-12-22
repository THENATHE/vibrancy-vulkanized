package net.typho.vibrancy.mixin.light;

import com.thenathe.vibrancyvulkanized.render.SmoothedLight;
import net.caffeinemc.mods.sodium.client.model.light.data.ArrayLightDataCache;
import net.minecraft.core.SectionPos;
import net.typho.vibrancy.ext.LightDataCacheExt;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ArrayLightDataCache.class)
public abstract class ArrayLightDataCacheMixin implements LightDataCacheExt {
    @Unique
    private SmoothedLight vibrancy$smoothedLight;
    @Unique
    private SectionPos vibrancy$origin;

    @Shadow
    public abstract int get(int x, int y, int z);

    @Inject(
            method = "reset",
            at = @At("TAIL")
    )
    private void reset(SectionPos origin, CallbackInfo ci) {
        vibrancy$origin = origin;
    }

    @Override
    public SmoothedLight vibrancy$smoothedLight() {
        if (vibrancy$smoothedLight == null) {
            vibrancy$smoothedLight = new SmoothedLight(this::get);
        }

        if (vibrancy$origin != null) {
            vibrancy$smoothedLight.reset(vibrancy$origin.minBlockX(), vibrancy$origin.minBlockY(), vibrancy$origin.minBlockZ());
            vibrancy$origin = null;
        }

        return vibrancy$smoothedLight;
    }
}
