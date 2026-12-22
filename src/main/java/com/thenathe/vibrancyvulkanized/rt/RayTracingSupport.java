package com.thenathe.vibrancyvulkanized.rt;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.BackendCreationException;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanFeatureSets;
import com.mojang.renderpearl.backend.vulkan.VulkanUtils;
import com.mojang.renderpearl.backend.vulkan.init.FeatureSet;
import com.mojang.renderpearl.backend.vulkan.init.VulkanFeature;
import com.mojang.renderpearl.backend.vulkan.init.VulkanPNextStruct;
import com.mojang.renderpearl.frontend.FrontendGpuDevice;
import com.thenathe.vibrancyvulkanized.GlobalIllumination;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.rt.mixin.FrontendGpuDeviceAccessor;
import com.thenathe.vibrancyvulkanized.rt.mixin.VulkanDeviceAccessor;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;
import org.lwjgl.vulkan.VkPhysicalDeviceAccelerationStructureFeaturesKHR;
import org.lwjgl.vulkan.VkPhysicalDeviceRayQueryFeaturesKHR;

/** Whether the running game can trace rays, decided only by what the device offered and the game enabled. */
public final class RayTracingSupport {
    /** Leaves the device exactly as the game creates it. */
    private static final boolean DISABLED = Boolean.getBoolean("vibrancy.rt.disable");
    /** For tests: asks for an extension no device has, which takes the same path as a graphics card without ray tracing. */
    private static final boolean SIMULATE_MISSING = Boolean.getBoolean("vibrancy.rt.simulateMissing");

    /** The device is made only once, with or without the features. */
    private static boolean isRequested;
    private static @Nullable FeatureSet featureSet;
    private static @Nullable VulkanDevice device;
    private static @Nullable String unavailableReason;
    private static boolean needsRestart;

    private RayTracingSupport() {
    }

    /**
     * Called when the game puts together what it asks the graphics device for, which is after the config file was read. Some
     * drivers could have trouble with these features, so only those who use them should get them.
     */
    public static boolean request() {
        isRequested = !DISABLED && (VibrancySettings.hardwareRayTracing || VibrancySettings.globalIllumination == GlobalIllumination.RAY_TRACED);
        return isRequested;
    }

    /** Whether the device could trace rays, but was made without that because the setting was off. */
    public static boolean needsRestart() {
        detect();
        return needsRestart;
    }

    public static synchronized FeatureSet featureSet() {
        if (featureSet == null) {
            VulkanPNextStruct accelerationStructure = new VulkanPNextStruct(VkPhysicalDeviceAccelerationStructureFeaturesKHR.class);
            VulkanPNextStruct rayQuery = new VulkanPNextStruct(VkPhysicalDeviceRayQueryFeaturesKHR.class);
            Set<String> extensions = new HashSet<>(Set.of("VK_KHR_acceleration_structure", "VK_KHR_ray_query", "VK_KHR_deferred_host_operations"));
            if (SIMULATE_MISSING) {
                extensions.add("VK_VIBRANCY_not_a_real_extension");
            }
            featureSet = new FeatureSet("Vibrancy ray query", extensions, Set.of(
                    new VulkanFeature(accelerationStructure, "accelerationStructure"),
                    new VulkanFeature(rayQuery, "rayQuery"),
                    new VulkanFeature(VulkanFeatureSets.VK12_FEATURES_STRUCT, "bufferDeviceAddress")));
        }
        return featureSet;
    }

    /** The answer for the running game. Needs the graphics device, so call it from the render thread once the game has started. */
    public static boolean isAvailable() {
        detect();
        return device != null;
    }

    /** Why {@link #isAvailable()} is false, or null when it is true. */
    public static @Nullable String unavailableReason() {
        detect();
        return unavailableReason;
    }

    static VulkanDevice device() {
        if (!isAvailable()) {
            throw new IllegalStateException("Ray tracing is not available: " + unavailableReason);
        }
        return device;
    }

    /** For the log: which device it is and what was turned on for it. */
    static String describeDevice() {
        var info = RenderSystem.getDevice().getDeviceInfo();
        return "%s (%s, %s), with %s".formatted(info.name(), info.type(), info.driverInfo(), String.join(", ", new TreeSet<>(featureSet().extensions())));
    }

    private static void detect() {
        if (device == null && unavailableReason == null) {
            try {
                lookUpDevice();
            } catch (LinkageError | ClassCastException exception) {
                // the classes behind the graphics API are not a stable interface, an update of the game can change them
                unavailableReason = "this version of the game is not supported: " + exception;
            }
        }
    }

    private static void lookUpDevice() {
        if (DISABLED) {
            unavailableReason = "turned off with vibrancy.rt.disable";
        } else if (!(RenderSystem.getDevice() instanceof FrontendGpuDevice frontend)) {
            unavailableReason = "unknown graphics device " + RenderSystem.getDevice().getClass().getName();
        } else if (!(((FrontendGpuDeviceAccessor) frontend).getBackend() instanceof VulkanDevice vulkan)) {
            unavailableReason = "the game is running on " + frontend.getDeviceInfo().backendName() + ", not Vulkan";
        } else if (!((VulkanDeviceAccessor) vulkan).getEnabledFeatures().contains(featureSet())) {
            unavailableReason = describeMissing(vulkan);
        } else {
            device = vulkan;
        }
    }

    private static String describeMissing(VulkanDevice vulkan) {
        var physicalDevice = vulkan.vkDevice().getPhysicalDevice();
        try {
            Set<String> missingExtensions = featureSet().unsupportedExtensions(VulkanUtils.enumerateExtensions(physicalDevice));
            if (!missingExtensions.isEmpty()) {
                return "the graphics driver does not offer " + String.join(", ", new TreeSet<>(missingExtensions));
            }
        } catch (BackendCreationException exception) {
            return "the graphics driver's extensions could not be read: " + exception.getMessage();
        }
        Set<VulkanFeature> missingFeatures = featureSet().unsupportedFeatures(physicalDevice);
        if (!missingFeatures.isEmpty()) {
            return "the graphics driver does not support " + missingFeatures;
        }
        if (!isRequested) {
            needsRestart = true;
            return "it was off when the game started, and needs a restart to be turned on";
        }
        return "the game did not enable the ray tracing features";
    }
}
