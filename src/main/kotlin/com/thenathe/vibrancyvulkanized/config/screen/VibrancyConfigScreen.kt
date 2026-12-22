package com.thenathe.vibrancyvulkanized.config.screen

import com.thenathe.vibrancyvulkanized.config.SettingCategory
import com.thenathe.vibrancyvulkanized.config.SettingReload
import com.thenathe.vibrancyvulkanized.config.SettingsDraft
import com.thenathe.vibrancyvulkanized.config.VibrancyConfig
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.GuiPipeline
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.tabs.GridLayoutTab
import net.minecraft.client.gui.components.tabs.MenuTabBar
import net.minecraft.client.gui.components.tabs.TabManager
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout
import net.minecraft.client.gui.layouts.LinearLayout
import net.minecraft.client.gui.navigation.ScreenRectangle
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.network.chat.CommonComponents
import net.minecraft.network.chat.Component

/** One tab per [SettingCategory]. Nothing is changed until Done is pressed, Escape and Cancel leave everything as it was. */
class VibrancyConfigScreen(private val lastScreen: Screen?) : Screen(Component.translatable("config.vibrancy.title")) {
    private val draft = SettingsDraft(VibrancyConfig.store)
    private val layout = HeaderAndFooterLayout(this)
    private val tabManager = TabManager({ addRenderableWidget(it) }, { removeWidget(it) })
    private var tabs: List<CategoryTab> = listOf()
    private var tabBar: MenuTabBar? = null

    override fun init() {
        tabs = SettingCategory.entries.map { category ->
            CategoryTab(SettingsList(minecraft, width, draft, VibrancyConfig.store.settings.filter { it.category == category }))
        }

        val builder = MenuTabBar.builder(tabManager, width)
        SettingCategory.entries.zip(tabs).forEach { (category, tab) -> builder.addTab(category.label, tab) }
        val tabBar = builder.build()
        this.tabBar = tabBar
        addRenderableWidget(tabBar)

        val footer = layout.addToFooter(LinearLayout.horizontal().spacing(8))
        footer.addChild(Button.builder(Component.translatable("config.vibrancy.reset_all")) { resetAll() }.width(FOOTER_BUTTON_WIDTH).build())
        footer.addChild(Button.builder(CommonComponents.GUI_CANCEL) { onClose() }.width(FOOTER_BUTTON_WIDTH).build())
        footer.addChild(Button.builder(CommonComponents.GUI_DONE) { saveAndClose() }.width(FOOTER_BUTTON_WIDTH).build())
        layout.visitWidgets {
            it.tabOrderGroup = 1
            addRenderableWidget(it)
        }

        tabBar.selectTab(0, false)
        repositionElements()
    }

    override fun repositionElements() {
        val tabBar = tabBar ?: return

        tabBar.arrangeElements(width)
        val top = tabBar.rectangle.bottom()
        layout.headerHeight = top
        layout.arrangeElements()
        tabManager.setTabArea(ScreenRectangle(0, top, width, height - layout.footerHeight - top))
    }

    private fun resetAll() {
        VibrancyConfig.store.settings.forEach { draft.reset(it) }
        tabs.forEach { it.list.refresh() }
    }

    private fun saveAndClose() {
        val reload = draft.commit()
        onClose()

        when (reload) {
            SettingReload.NONE -> {}
            SettingReload.CHUNKS -> minecraft.levelExtractor.allChanged()
            SettingReload.RESOURCES -> minecraft.reloadResourcePacks()
        }
    }

    override fun keyPressed(event: KeyEvent) = tabBar?.keyPressed(event) == true || super.keyPressed(event)

    override fun extractRenderState(graphics: GuiGraphicsExtractor) {
        super.extractRenderState(graphics)
        graphics.blit(GuiPipeline.TEXTURED, FOOTER_SEPARATOR, 0, height - layout.footerHeight, 0f, 0f, width, 2, 32, 2)
    }

    override fun extractMenuBackground(graphics: GuiGraphicsExtractor) {
        graphics.blit(GuiPipeline.TEXTURED, CreateWorldScreen.TAB_HEADER_BACKGROUND, 0, 0, 0f, 0f, width, layout.headerHeight, 16, 16)
        extractMenuBackground(graphics, 0, layout.headerHeight, width, height)
    }

    override fun onClose() = minecraft.gui.setScreen(lastScreen)

    private inner class CategoryTab(val list: SettingsList) : GridLayoutTab() {
        init {
            layout.addChild(list, 0, 0)
        }

        override fun doLayout(screenRectangle: ScreenRectangle) {
            list.updateSizeAndPosition(screenRectangle.width(), screenRectangle.height(), screenRectangle.top())
            super.doLayout(screenRectangle)
        }
    }

    private companion object {
        const val FOOTER_BUTTON_WIDTH = 100
    }
}
