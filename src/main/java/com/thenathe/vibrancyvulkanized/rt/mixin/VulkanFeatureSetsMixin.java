package com.thenathe.vibrancyvulkanized.rt.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.renderpearl.backend.vulkan.VulkanFeatureSets;
import com.mojang.renderpearl.backend.vulkan.init.FeatureSet;
import com.thenathe.vibrancyvulkanized.rt.RayTracingSupport;
import java.util.HashSet;
import java.util.Set;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(VulkanFeatureSets.class)
abstract class VulkanFeatureSetsMixin {
    /** The game enables an optional set only where the device has every extension and feature in it. */
    @ModifyReturnValue(method = "optionalFeatureSets", at = @At("RETURN"))
    private static Set<FeatureSet> addRayTracing(Set<FeatureSet> original) {
        if (!RayTracingSupport.request()) {
            return original;
        }
        Set<FeatureSet> sets = new HashSet<>(original);
        sets.add(RayTracingSupport.featureSet());
        return sets;
    }
}
