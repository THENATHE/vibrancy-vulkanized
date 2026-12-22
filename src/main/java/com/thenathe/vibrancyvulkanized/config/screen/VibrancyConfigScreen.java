package com.thenathe.vibrancyvulkanized.config.screen;

import com.thenathe.vibrancyvulkanized.config.Setting;
import com.thenathe.vibrancyvulkanized.config.SettingCategory;
import com.thenathe.vibrancyvulkanized.config.SettingReload;
import com.thenathe.vibrancyvulkanized.config.SettingsDraft;
import com.thenathe.vibrancyvulkanized.config.VibrancyConfig;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.tabs.GridLayoutTab;
import net.minecraft.client.gui.components.tabs.MenuTabBar;
import net.minecraft.client.gui.components.tabs.TabManager;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/** One tab per {@link SettingCategory}. Nothing is changed until Done is pressed, Escape and Cancel leave everything as it was. */
public final class VibrancyConfigScreen extends Screen {
    private static final int FOOTER_BUTTON_WIDTH = 100;

    private final @Nullable Screen lastScreen;
    private final SettingsDraft draft = new SettingsDraft(VibrancyConfig.getStore());
    private final HeaderAndFooterLayout layout = new HeaderAndFooterLayout(this);
    private final TabManager tabManager = new TabManager(this::addRenderableWidget, this::removeWidget);
    private List<CategoryTab> tabs = List.of();
    private @Nullable MenuTabBar tabBar;

    public VibrancyConfigScreen(@Nullable Screen lastScreen) {
        super(Component.translatable("config.vibrancy.title"));
        this.lastScreen = lastScreen;
    }

    @Override
    protected void init() {
        tabs = new ArrayList<>();
        var builder = MenuTabBar.builder(tabManager, width);

        for (SettingCategory category : SettingCategory.values()) {
            List<Setting<?>> settings = VibrancyConfig.getStore().getSettings().stream()
                    .filter(setting -> setting.getCategory() == category)
                    .toList();
            var tab = new CategoryTab(new SettingsList(minecraft, width, draft, settings));

            tabs.add(tab);
            builder.addTab(category.getLabel(), tab);
        }

        tabBar = builder.build();
        addRenderableWidget(tabBar);

        LinearLayout footer = layout.addToFooter(LinearLayout.horizontal().spacing(8));
        footer.addChild(Button.builder(Component.translatable("config.vibrancy.reset_all"), button -> resetAll()).width(FOOTER_BUTTON_WIDTH).build());
        footer.addChild(Button.builder(CommonComponents.GUI_CANCEL, button -> onClose()).width(FOOTER_BUTTON_WIDTH).build());
        footer.addChild(Button.builder(CommonComponents.GUI_DONE, button -> saveAndClose()).width(FOOTER_BUTTON_WIDTH).build());
        layout.visitWidgets(widget -> {
            widget.setTabOrderGroup(1);
            addRenderableWidget(widget);
        });

        tabBar.selectTab(0, false);
        repositionElements();
    }

    @Override
    protected void repositionElements() {
        if (tabBar == null) {
            return;
        }

        tabBar.arrangeElements(width);
        int top = tabBar.getRectangle().bottom();
        layout.setHeaderHeight(top);
        layout.arrangeElements();
        tabManager.setTabArea(new ScreenRectangle(0, top, width, height - layout.getFooterHeight() - top));
    }

    private void resetAll() {
        VibrancyConfig.getStore().getSettings().forEach(draft::reset);
        tabs.forEach(tab -> tab.list.refresh());
    }

    private void saveAndClose() {
        SettingReload reload = draft.commit();
        onClose();

        switch (reload) {
            case NONE -> {
            }
            case CHUNKS -> minecraft.levelExtractor.allChanged();
            case RESOURCES -> minecraft.reloadResourcePacks();
        }
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        return tabBar != null && tabBar.keyPressed(event) || super.keyPressed(event);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        super.extractRenderState(graphics);
        graphics.blit(GuiPipeline.TEXTURED, FOOTER_SEPARATOR, 0, height - layout.getFooterHeight(), 0f, 0f, width, 2, 32, 2);
    }

    @Override
    protected void extractMenuBackground(GuiGraphicsExtractor graphics) {
        graphics.blit(GuiPipeline.TEXTURED, CreateWorldScreen.TAB_HEADER_BACKGROUND, 0, 0, 0f, 0f, width, layout.getHeaderHeight(), 16, 16);
        extractMenuBackground(graphics, 0, layout.getHeaderHeight(), width, height);
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(lastScreen);
    }

    private static final class CategoryTab extends GridLayoutTab {
        private final SettingsList list;

        private CategoryTab(SettingsList list) {
            this.list = list;
            layout.addChild(list, 0, 0);
        }

        @Override
        public void doLayout(ScreenRectangle screenRectangle) {
            list.updateSizeAndPosition(screenRectangle.width(), screenRectangle.height(), screenRectangle.top());
            super.doLayout(screenRectangle);
        }
    }
}
