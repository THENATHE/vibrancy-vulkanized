package com.thenathe.vibrancyvulkanized.config;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import com.thenathe.vibrancyvulkanized.config.screen.VibrancyConfigScreen;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.typho.vibrancy.Vibrancy;
import org.slf4j.Logger;

/** Loads the config file and opens its screen. */
public final class VibrancyConfig {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final SettingsStore store = new SettingsStore(
            FabricLoader.getInstance().getConfigDir().resolve("vibrancy_vulkanized.json"),
            VibrancyOptions.ALL
    );

    private static final KeyMapping openScreen = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.vibrancy.config",
            InputConstants.KEY_F7,
            KeyMapping.Category.register(Vibrancy.id("keys"))
    ));

    private VibrancyConfig() {
    }

    public static SettingsStore getStore() {
        return store;
    }

    public static void init() {
        store.load();

        // there is no graphics device before this
        ClientLifecycleEvents.CLIENT_STARTED.register(minecraft -> {
            store.setLowEnd(DeviceTier.isLowEnd(RenderSystem.getDevice().getDeviceInfo()));
            LOGGER.info("(Vibrancy) Using the defaults for {} devices", store.isLowEnd() ? "slow" : "fast");
        });
        ClientTickEvents.END_CLIENT_TICK.register(minecraft -> {
            while (openScreen.consumeClick()) {
                minecraft.gui.setScreen(new VibrancyConfigScreen(null));
            }
        });
    }
}
