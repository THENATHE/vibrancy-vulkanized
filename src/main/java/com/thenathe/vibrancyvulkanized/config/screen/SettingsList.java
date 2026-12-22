package com.thenathe.vibrancyvulkanized.config.screen;

import com.thenathe.vibrancyvulkanized.config.BooleanSetting;
import com.thenathe.vibrancyvulkanized.config.ChoiceSetting;
import com.thenathe.vibrancyvulkanized.config.NumberSetting;
import com.thenathe.vibrancyvulkanized.config.Setting;
import com.thenathe.vibrancyvulkanized.config.SettingsDraft;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.FocusableTextWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/** A page of settings, each with a button that resets it. */
public final class SettingsList extends ContainerObjectSelectionList<SettingsList.Row> {
    private static final int ROW_HEIGHT = 25;
    private static final int HEADER_HEIGHT = 18;
    private static final int HEADER_PADDING = 8;
    private static final int CONTROL_WIDTH = 250;
    private static final int CONTROL_HEIGHT = 20;
    private static final int GAP = 6;
    private static final int RESET_WIDTH = 50;

    private final SettingsDraft draft;

    public SettingsList(Minecraft minecraft, int width, SettingsDraft draft, List<Setting<?>> settings) {
        super(minecraft, width, 0, 0, ROW_HEIGHT);
        this.draft = draft;
        centerListVertically = false;

        var sections = new LinkedHashMap<String, List<Setting<?>>>();

        for (Setting<?> setting : settings) {
            sections.computeIfAbsent(setting.getSection(), section -> new ArrayList<>()).add(setting);
        }

        sections.forEach((section, content) -> {
            if (sections.size() > 1) {
                int paddingTop = children().isEmpty() ? 0 : HEADER_PADDING;
                addEntry(new HeaderRow(Component.translatable(Setting.KEY_PREFIX + section), paddingTop), paddingTop + HEADER_HEIGHT);
            }

            content.forEach(setting -> addEntry(new SettingRow<>(setting)));
        });
    }

    public void refresh() {
        children().forEach(Row::refresh);
    }

    @Override
    public int getRowWidth() {
        return CONTROL_WIDTH + GAP + RESET_WIDTH;
    }

    // the screen draws both around the whole tab
    @Override
    protected void extractListBackground(GuiGraphicsExtractor graphics) {
    }

    @Override
    protected void extractListSeparators(GuiGraphicsExtractor graphics) {
    }

    public abstract static class Row extends ContainerObjectSelectionList.Entry<Row> {
        /** Shows what is in the draft now. */
        void refresh() {
        }
    }

    private final class HeaderRow extends Row {
        private final FocusableTextWidget widget;
        private final int paddingTop;

        private HeaderRow(Component text, int paddingTop) {
            this.paddingTop = paddingTop;
            widget = FocusableTextWidget.builder(text, minecraft.font)
                    .alwaysShowBorder(false)
                    .backgroundFill(FocusableTextWidget.BackgroundFill.ON_FOCUS)
                    .build();
        }

        @Override
        public void extractContent(GuiGraphicsExtractor graphics, boolean hovered) {
            widget.setPosition(SettingsList.this.width / 2 - widget.getWidth() / 2, getContentY() + paddingTop);
            widget.extractRenderState(graphics);
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return List.of(widget);
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return List.of(widget);
        }
    }

    private final class SettingRow<T> extends Row {
        private final Setting<T> setting;
        private final @Nullable Component unavailableReason;
        private final AbstractWidget control;
        private final Button reset;

        private SettingRow(Setting<T> setting) {
            this.setting = setting;
            unavailableReason = setting.unavailableReason();
            control = createControl();
            reset = Button.builder(Component.translatable("controls.reset"), button -> {
                draft.reset(setting);
                refresh();
            })
                    .size(RESET_WIDTH, CONTROL_HEIGHT)
                    .createNarration(message -> Component.translatable("narrator.controls.reset", setting.getLabel()))
                    .build();
            updateReset();
        }

        private AbstractWidget createControl() {
            AbstractWidget widget = switch (setting) {
                case NumberSetting<?> number -> new NumberSlider<>(number, this::updateReset);
                case BooleanSetting toggle -> cycleButton(toggle, List.of(true, false));
                case ChoiceSetting<?> choice -> choiceButton(choice);
            };

            widget.active = unavailableReason == null;
            widget.setTooltip(createTooltip());
            return widget;
        }

        private @Nullable Tooltip createTooltip() {
            Component text = unavailableReason == null ? setting.getTooltip() : unavailableTooltip(unavailableReason);
            return text == null ? null : Tooltip.create(text);
        }

        /** A switch doesn't show its value then, as "ON" would look as if it were in use. */
        private Component unavailableTooltip(Component reason) {
            if (setting instanceof BooleanSetting) {
                return reason.copy().append("\n\n").append(Component.translatable("config.vibrancy.unavailable.kept", setting.describe(draft.get(setting))));
            }

            return reason;
        }

        private <V> Component describe(Setting<V> setting, V value) {
            return unavailableReason != null && setting instanceof BooleanSetting ? Component.translatable("config.vibrancy.unavailable") : setting.describe(value);
        }

        private <V> AbstractWidget choiceButton(ChoiceSetting<V> setting) {
            return cycleButton(setting, setting.getValues());
        }

        private <V> AbstractWidget cycleButton(Setting<V> setting, List<V> values) {
            return CycleButton.builder(value -> describe(setting, value), draft.get(setting))
                    .withValues(values)
                    .withTooltip(value -> createTooltip())
                    .create(0, 0, CONTROL_WIDTH, CONTROL_HEIGHT, setting.getLabel(), (button, value) -> {
                        draft.set(setting, value);
                        updateReset();
                    });
        }

        private void updateReset() {
            reset.active = unavailableReason == null && !draft.isDefault(setting);
        }

        @Override
        @SuppressWarnings("unchecked")
        void refresh() {
            // a widget that is replaced would keep the focus and lose it at the next key
            if (control instanceof NumberSlider<?> slider) {
                slider.refresh();
            } else {
                ((CycleButton<T>) control).setValue(draft.get(setting));
            }

            updateReset();
        }

        @Override
        public void extractContent(GuiGraphicsExtractor graphics, boolean hovered) {
            control.setPosition(getContentX(), getContentY());
            control.extractRenderState(graphics);
            reset.setPosition(getContentX() + CONTROL_WIDTH + GAP, getContentY());
            reset.extractRenderState(graphics);
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return List.of(control, reset);
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return List.of(control, reset);
        }
    }

    private final class NumberSlider<T extends Number> extends AbstractSliderButton {
        private final NumberSetting<T> setting;
        private final Runnable onChange;

        private NumberSlider(NumberSetting<T> setting, Runnable onChange) {
            super(0, 0, CONTROL_WIDTH, CONTROL_HEIGHT, CommonComponents.EMPTY, 0);
            this.setting = setting;
            this.onChange = onChange;
            refresh();
        }

        private void refresh() {
            value = (double) setting.toStep(draft.get(setting)) / setting.getSteps();
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(CommonComponents.optionNameValue(setting.getLabel(), setting.describe(draft.get(setting))));
        }

        @Override
        protected void applyValue() {
            T chosen = setting.atStep((int) Math.round(value * setting.getSteps()));

            if (!chosen.equals(draft.get(setting))) {
                draft.set(setting, chosen);
                onChange.run();
            }
        }

        // the arrow keys usually move by a pixel, which is less than a step
        @Override
        public boolean keyPressed(KeyEvent event) {
            if (canChangeValue && (event.isLeft() || event.isRight())) {
                int step = setting.toStep(draft.get(setting)) + (event.isRight() ? 1 : -1);
                setValue((double) step / setting.getSteps());
                return true;
            }

            return super.keyPressed(event);
        }
    }
}
