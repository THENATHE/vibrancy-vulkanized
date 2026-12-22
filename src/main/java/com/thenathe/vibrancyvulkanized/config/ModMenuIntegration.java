package com.thenathe.vibrancyvulkanized.config;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import com.thenathe.vibrancyvulkanized.config.screen.VibrancyConfigScreen;

/** Only loaded by Mod Menu itself. */
public final class ModMenuIntegration implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return VibrancyConfigScreen::new;
    }
}
