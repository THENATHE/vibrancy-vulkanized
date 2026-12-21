package net.typho.vibrancy.mixin.storage;

import net.caffeinemc.mods.sodium.client.gpu.arena.ArenaAggregator;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.typho.vibrancy.Vibrancy;
import net.typho.vibrancy.ext.RenderRegionExt;
import net.typho.vibrancy.storage.BlockLightStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(RenderRegion.class)
public abstract class RenderRegionMixin implements RenderRegionExt {
    @Unique
    private BlockLightStorage vibrancy$blockLightStorage;
    @Unique
    private int vibrancy$geometryVersion;

    @Inject(
            method = "<init>",
            at = @At("TAIL")
    )
    private void init(int x, int y, int z, ArenaAggregator arenaAggregator, CallbackInfo ci) {
        vibrancy$blockLightStorage = new BlockLightStorage((RenderRegion) (Object) this);
    }

    @Override
    public BlockLightStorage vibrancy$getBlockLightStorage() {
        return vibrancy$blockLightStorage;
    }

    @Override
    public int vibrancy$getGeometryVersion() {
        return vibrancy$geometryVersion;
    }

    @Override
    public void vibrancy$onGeometryChanged() {
        vibrancy$geometryVersion++;
    }

    @Inject(
            method = "delete",
            at = @At("TAIL")
    )
    private void delete(CallbackInfo ci) {
        vibrancy$blockLightStorage.close();
        vibrancy$geometryVersion++;
    }

    @Inject(
            method = {"onGeometryBufferChange", "onGeometrySegmentChange"},
            at = @At("TAIL")
    )
    private void onGeometryChange(CallbackInfo ci) {
        vibrancy$geometryVersion++;
    }

    @Inject(
            method = "addSection",
            at = @At("TAIL")
    )
    private void addSection(
            RenderSection section,
            CallbackInfo ci
    ) {
        Vibrancy.onSectionAdded(section);
    }

    @Inject(
            method = "removeSection",
            at = @At("TAIL")
    )
    private void removeSection(
            RenderSection section,
            CallbackInfo ci
    ) {
        vibrancy$geometryVersion++;
        vibrancy$blockLightStorage.onSectionRemoved(section);
    }
}
