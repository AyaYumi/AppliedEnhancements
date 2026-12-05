package com.appliedenhancements.devices.client;

import java.util.EnumMap;
import java.util.Locale;
import appeng.client.gui.Icon;
import appeng.client.gui.style.BackgroundGenerator;
import net.minecraft.client.gui.components.Button;
import com.appliedenhancements.devices.TransferMenu;
import com.appliedenhancements.devices.TransferSettings;
import com.appliedenhancements.devices.TransferSettings.Field;
import com.appliedenhancements.devices.interfaceblock.EnhancedInterfaceMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import static com.appliedenhancements.devices.client.TransferButtons.label;

final class TransferPanel extends Screen {
    enum Page {
        EXTRACT(Icon.FILTER_ON_EXTRACT_ENABLED), SPEED(Icon.SCHEDULING_ROUND_ROBIN), AMOUNT(Icon.SORT_BY_AMOUNT);

        final Icon icon;

        Page(Icon icon) { this.icon = icon; }

        Component title(TransferMenu menu) {
            return label(switch (this) {
                case EXTRACT -> "extract";
                case SPEED -> "speed";
                case AMOUNT -> menu.kind() == TransferSettings.Kind.IMPORT ? "import_amount" : "export_amount";
            });
        }
    }

    private static final int PADDING = 8;
    private static final int GAP = 6;
    private static final int LABEL_Y = 22;
    private static final int FIELD_Y = 35;
    private static final int FIELD_HEIGHT = 16;
    private static final int ROW_STEP = FIELD_HEIGHT + GAP;
    private static final int BACK_HEIGHT = 18;
    private static final int INK = 0xff413f54;
    private final TransferMenu menu;
    private final Page page;
    private final EnumMap<Field, NumberBox> fields = new EnumMap<>(Field.class);
    private int left, top, panelWidth, panelHeight, footerY;
    private int probeX, workX;
    private boolean invalid;

    TransferPanel(TransferMenu menu, Page page) {
        super(page.title(menu));
        this.menu = menu;
        this.page = page;
    }

    @Override
    protected void init() {
        var back = Component.translatable("gui.back");
        int backWidth = Math.max(40, font.width(back) + 12);
        int contentWidth = font.width(title);
        int contentBottom = FIELD_Y + FIELD_HEIGHT;
        int fieldWidth = 0;
        if (page == Page.EXTRACT) {
            contentWidth = Math.max(contentWidth, Math.max(InterfaceFaceButton.GRID_WIDTH, font.width(label("choose_inputs"))));
            contentBottom = FIELD_Y + InterfaceFaceButton.GRID_HEIGHT;
        } else {
            contentWidth = Math.max(contentWidth, font.width(label("invalid")) + GAP + backWidth);
            if (page == Page.AMOUNT) {
                contentWidth = Math.max(contentWidth, Math.max(font.width(label("amount_units")),
                        font.width(Long.toString(Long.MAX_VALUE)) + 10));
            } else {
                int rowLabelWidth = Math.max(font.width(label("input")), font.width(label("output")));
                fieldWidth = Math.max(font.width(Integer.toString(Integer.MAX_VALUE)) + 10,
                        Math.max(font.width(label("probe_ticks")), font.width(label("work_ticks"))));
                contentWidth = Math.max(contentWidth, rowLabelWidth + 2 * (GAP + fieldWidth));
                if (menu.kind() == TransferSettings.Kind.INTERFACE) contentBottom += ROW_STEP;
            }
        }
        panelWidth = Math.max(contentWidth, backWidth) + 2 * PADDING;
        panelHeight = contentBottom + GAP + BACK_HEIGHT + PADDING;
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        footerY = top + contentBottom + GAP;
        if (page == Page.EXTRACT) {
            var host = ((EnhancedInterfaceMenu) menu).getHost().getBlockEntity();
            InterfaceFaceButton.addGrid(left + (panelWidth - InterfaceFaceButton.GRID_WIDTH) / 2, top + FIELD_Y,
                    host, true, () -> menu.transferValues().inputs(),
                    edit -> menu.editTransfer(new TransferSettings.Edit(Field.FACE, edit.enabled() ? 1 : 0, edit.face())),
                    this::addRenderableWidget);
        } else if (page == Page.AMOUNT) {
            var amount = addField(Field.AMOUNT, left + PADDING, top + FIELD_Y, contentWidth);
            setInitialFocus(amount);
            amount.setHighlightPos(0);
        } else {
            int y = top + FIELD_Y;
            workX = left + panelWidth - PADDING - fieldWidth;
            probeX = workX - GAP - fieldWidth;
            if (menu.kind() != TransferSettings.Kind.EXPORT) {
                addField(Field.INPUT_PROBE, probeX, y, fieldWidth);
                addField(Field.INPUT_WORK, workX, y, fieldWidth);
                y += ROW_STEP;
            }
            if (menu.kind() != TransferSettings.Kind.IMPORT) {
                addField(Field.OUTPUT_PROBE, probeX, y, fieldWidth);
                addField(Field.OUTPUT_WORK, workX, y, fieldWidth);
            }
        }
        int backX = page == Page.EXTRACT ? (panelWidth - backWidth) / 2 : panelWidth - PADDING - backWidth;
        addRenderableWidget(Button.builder(back, ignored -> onClose()).bounds(left + backX, footerY, backWidth, BACK_HEIGHT).build());
    }

    @Override
    public void tick() {
        if (minecraft.player == null || minecraft.player.containerMenu != menu) {
            onClose();
            return;
        }
        fields.values().forEach(NumberBox::refresh);
    }

    private NumberBox addField(Field field, int x, int y, int boxWidth) {
        var previous = fields.get(field);
        var box = new NumberBox(field, x, y, boxWidth);
        if (previous != null && previous.edited) {
            box.setValue(previous.getValue());
        } else {
            box.reset();
        }
        fields.put(field, addRenderableWidget(box));
        return box;
    }

    private long value(Field field) {
        var settings = menu.transferValues();
        return switch (field) {
            case INPUT_PROBE -> settings.inputProbe();
            case INPUT_WORK -> settings.inputWork();
            case OUTPUT_PROBE -> settings.outputProbe();
            case OUTPUT_WORK -> settings.outputWork();
            case AMOUNT -> settings.transferLimit();
            default -> throw new IllegalArgumentException("Not a numeric transfer setting");
        };
    }

    private final class NumberBox extends EditBox {
        private final Field field;
        private boolean edited;

        NumberBox(Field field, int x, int y, int boxWidth) {
            super(TransferPanel.this.font, x, y, boxWidth, FIELD_HEIGHT,
                    field == Field.AMOUNT ? TransferPanel.this.title : label(field.name().toLowerCase(Locale.ROOT)));
            this.field = field;
            setMaxLength(field == Field.AMOUNT ? 32 : 10);
            setResponder(text -> {
                edited = true;
                invalid = parsed() < 1;
                setTextColor(invalid ? 0xffff7777 : 0xfff2f2f2);
            });
        }

        private long parsed() {
            try { return field == Field.AMOUNT ? Long.parseLong(getValue()) : Integer.parseInt(getValue()); }
            catch (NumberFormatException ignored) { return 0; }
        }

        private void reset() {
            setValue(Long.toString(value(field)));
            edited = false;
        }

        void refresh() {
            if (!edited && parsed() != value(field)) {
                reset();
                if (isFocused()) setHighlightPos(0);
            }
        }

        void commit() {
            if (!edited) return;
            long number = parsed();
            if (number > 0 && number != value(field)) {
                menu.editTransfer(new TransferSettings.Edit(field, number, 0));
            }
            reset();
            invalid = number <= 0;
        }

        @Override
        public void setFocused(boolean focus) {
            if (!focus && isFocused()) commit();
            super.setFocused(focus);
        }
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if ((key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) && getFocused() instanceof NumberBox box) {
            box.commit();
            box.setHighlightPos(0);
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void onClose() {
        if (minecraft.player != null && minecraft.player.containerMenu == menu) {
            fields.values().forEach(NumberBox::commit);
        }
        super.onClose();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0x78000000);
        BackgroundGenerator.draw(panelWidth, panelHeight, graphics, left, top);
        graphics.drawString(font, title, left + PADDING, top + PADDING, INK, false);
        if (page == Page.EXTRACT) {
            graphics.drawString(font, label("choose_inputs"), left + PADDING, top + LABEL_Y, INK, false);
        } else if (page == Page.AMOUNT) {
            graphics.drawString(font, label("amount_units"), left + PADDING, top + LABEL_Y, INK, false);
        } else if (page == Page.SPEED) {
            graphics.drawString(font, label("probe_ticks"), probeX, top + LABEL_Y, INK, false);
            graphics.drawString(font, label("work_ticks"), workX, top + LABEL_Y, INK, false);
            int y = top + FIELD_Y + (FIELD_HEIGHT - font.lineHeight) / 2;
            if (menu.kind() != TransferSettings.Kind.EXPORT) {
                graphics.drawString(font, label("input"), left + PADDING, y, INK, false);
                y += ROW_STEP;
            }
            if (menu.kind() != TransferSettings.Kind.IMPORT) graphics.drawString(font, label("output"), left + PADDING, y, INK, false);
        }
        if (invalid) graphics.drawString(font, label("invalid"), left + PADDING,
                footerY + (BACK_HEIGHT - font.lineHeight) / 2, 0xffa02e2e, false);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
