package com.thenathe.vibrancyvulkanized.config

import com.mojang.blaze3d.platform.InputConstants
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.logging.LogUtils
import com.thenathe.vibrancyvulkanized.config.screen.VibrancyConfigScreen
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.KeyMapping
import net.typho.vibrancy.Vibrancy

/** Loads the config file and opens its screen. */
object VibrancyConfig {
    private val LOGGER = LogUtils.getLogger()

    val store = SettingsStore(FabricLoader.getInstance().configDir.resolve("vibrancy_vulkanized.json"), VibrancyOptions.all)

    private val openScreen = KeyMappingHelper.registerKeyMapping(KeyMapping(
        "key.vibrancy.config",
        InputConstants.KEY_F7,
        KeyMapping.Category.register(Vibrancy.id("keys"))
    ))

    fun init() {
        store.load()

        // there is no graphics device before this
        ClientLifecycleEvents.CLIENT_STARTED.register {
            store.isLowEnd = DeviceTier.isLowEnd(RenderSystem.getDevice().deviceInfo)
            LOGGER.info("(Vibrancy) Using the defaults for {} devices", if (store.isLowEnd) "slow" else "fast")
        }
        ClientTickEvents.END_CLIENT_TICK.register { minecraft ->
            while (openScreen.consumeClick()) {
                minecraft.gui.setScreen(VibrancyConfigScreen(null))
            }
        }
    }
}
