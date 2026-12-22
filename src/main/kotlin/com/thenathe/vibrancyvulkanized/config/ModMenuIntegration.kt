package com.thenathe.vibrancyvulkanized.config

import com.terraformersmc.modmenu.api.ConfigScreenFactory
import com.terraformersmc.modmenu.api.ModMenuApi
import com.thenathe.vibrancyvulkanized.config.screen.VibrancyConfigScreen
import net.minecraft.client.gui.screens.Screen

/** Only loaded by Mod Menu itself. */
object ModMenuIntegration : ModMenuApi {
    override fun getModConfigScreenFactory() = ConfigScreenFactory { parent: Screen? -> VibrancyConfigScreen(parent) }
}
