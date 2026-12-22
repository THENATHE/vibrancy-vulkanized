package com.thenathe.vibrancyvulkanized.config.screen

import com.thenathe.vibrancyvulkanized.config.BooleanSetting
import com.thenathe.vibrancyvulkanized.config.ChoiceSetting
import com.thenathe.vibrancyvulkanized.config.NumberSetting
import com.thenathe.vibrancyvulkanized.config.Setting
import com.thenathe.vibrancyvulkanized.config.SettingsDraft
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractSliderButton
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.ContainerObjectSelectionList
import net.minecraft.client.gui.components.CycleButton
import net.minecraft.client.gui.components.FocusableTextWidget
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.input.KeyEvent
import net.minecraft.network.chat.CommonComponents
import net.minecraft.network.chat.Component

/** A page of settings, each with a button that resets it. */
class SettingsList(minecraft: Minecraft, width: Int, private val draft: SettingsDraft, settings: List<Setting<*>>) :
    ContainerObjectSelectionList<SettingsList.Row>(minecraft, width, 0, 0, ROW_HEIGHT) {

    init {
        centerListVertically = false
        val sections = settings.groupBy { it.section }

        for ((section, content) in sections) {
            if (sections.size > 1) {
                val paddingTop = if (children().isEmpty()) 0 else HEADER_PADDING
                addEntry(HeaderRow(Component.translatable("${Setting.KEY_PREFIX}$section"), paddingTop), paddingTop + HEADER_HEIGHT)
            }

            content.forEach { addEntry(SettingRow(it)) }
        }
    }

    fun refresh() = children().forEach { it.refresh() }

    override fun getRowWidth() = CONTROL_WIDTH + GAP + RESET_WIDTH

    // the screen draws both around the whole tab
    override fun extractListBackground(graphics: GuiGraphicsExtractor) {}

    override fun extractListSeparators(graphics: GuiGraphicsExtractor) {}

    abstract class Row : ContainerObjectSelectionList.Entry<Row>() {
        /** Shows what is in the draft now. */
        open fun refresh() {}
    }

    private inner class HeaderRow(text: Component, private val paddingTop: Int) : Row() {
        private val widget = FocusableTextWidget.builder(text, minecraft.font)
            .alwaysShowBorder(false)
            .backgroundFill(FocusableTextWidget.BackgroundFill.ON_FOCUS)
            .build()

        override fun extractContent(graphics: GuiGraphicsExtractor, hovered: Boolean) {
            widget.setPosition(this@SettingsList.width / 2 - widget.width / 2, contentY + paddingTop)
            widget.extractRenderState(graphics)
        }

        override fun children() = listOf(widget)

        override fun narratables() = listOf(widget)
    }

    private inner class SettingRow<T : Any>(private val setting: Setting<T>) : Row() {
        private val unavailableReason = setting.unavailableReason()
        private val tooltip: Tooltip?
            get() = (unavailableTooltip() ?: setting.tooltip)?.let { Tooltip.create(it) }
        private var control = createControl()
        private val reset = Button.builder(Component.translatable("controls.reset")) {
            draft.reset(setting)
            refresh()
        }
            .size(RESET_WIDTH, CONTROL_HEIGHT)
            .createNarration { Component.translatable("narrator.controls.reset", setting.label) }
            .build()

        init {
            updateReset()
        }

        private fun createControl(): AbstractWidget {
            val widget = when (setting) {
                is NumberSetting<*> -> NumberSlider(setting) { updateReset() }
                is BooleanSetting -> cycleButton(setting, listOf(true, false))
                is ChoiceSetting<*> -> choiceButton(setting)
            }

            widget.active = unavailableReason == null
            widget.setTooltip(tooltip)
            return widget
        }

        /** A switch doesn't show its value then, as "ON" would look as if it were in use. */
        private fun unavailableTooltip(): Component? =
            if (unavailableReason != null && setting is BooleanSetting) {
                unavailableReason.copy().append("\n\n").append(Component.translatable("config.vibrancy.unavailable.kept", setting.describe(draft[setting])))
            } else {
                unavailableReason
            }

        private fun <V : Any> describe(setting: Setting<V>, value: V): Component =
            if (unavailableReason != null && setting is BooleanSetting) Component.translatable("config.vibrancy.unavailable") else setting.describe(value)

        private fun <V : Any> choiceButton(setting: ChoiceSetting<V>) = cycleButton(setting, setting.values)

        private fun <V : Any> cycleButton(setting: Setting<V>, values: List<V>): AbstractWidget =
            CycleButton.builder({ describe(setting, it) }, draft[setting])
                .withValues(values)
                .withTooltip { tooltip }
                .create(0, 0, CONTROL_WIDTH, CONTROL_HEIGHT, setting.label) { _, value ->
                    draft[setting] = value
                    updateReset()
                }

        private fun updateReset() {
            reset.active = unavailableReason == null && !draft.isDefault(setting)
        }

        override fun refresh() {
            // a widget that is replaced would keep the focus and lose it at the next key
            when (val control = control) {
                is NumberSlider<*> -> control.refresh()
                else -> @Suppress("UNCHECKED_CAST") (control as CycleButton<T>).setValue(draft[setting])
            }

            updateReset()
        }

        override fun extractContent(graphics: GuiGraphicsExtractor, hovered: Boolean) {
            control.setPosition(contentX, contentY)
            control.extractRenderState(graphics)
            reset.setPosition(contentX + CONTROL_WIDTH + GAP, contentY)
            reset.extractRenderState(graphics)
        }

        override fun children() = listOf(control, reset)

        override fun narratables() = listOf(control, reset)
    }

    private inner class NumberSlider<T : Number>(private val setting: NumberSetting<T>, private val onChange: () -> Unit) :
        AbstractSliderButton(0, 0, CONTROL_WIDTH, CONTROL_HEIGHT, CommonComponents.EMPTY, 0.0) {

        init {
            refresh()
        }

        fun refresh() {
            value = setting.toStep(draft[setting]).toDouble() / setting.steps
            updateMessage()
        }

        override fun updateMessage() {
            // assigning to message would go past this and leave the slider without a text while it is inactive
            setMessage(CommonComponents.optionNameValue(setting.label, setting.describe(draft[setting])))
        }

        override fun applyValue() {
            val chosen = setting.atStep(Math.round(value * setting.steps).toInt())

            if (chosen != draft[setting]) {
                draft[setting] = chosen
                onChange()
            }
        }

        // the arrow keys usually move by a pixel, which is less than a step
        override fun keyPressed(event: KeyEvent): Boolean {
            if (canChangeValue && (event.isLeft || event.isRight)) {
                val step = setting.toStep(draft[setting]) + if (event.isRight) 1 else -1
                setValue(step.toDouble() / setting.steps)
                return true
            }

            return super.keyPressed(event)
        }
    }

    private companion object {
        const val ROW_HEIGHT = 25
        const val HEADER_HEIGHT = 18
        const val HEADER_PADDING = 8
        const val CONTROL_WIDTH = 250
        const val CONTROL_HEIGHT = 20
        const val GAP = 6
        const val RESET_WIDTH = 50
    }
}
