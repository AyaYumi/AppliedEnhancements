package com.appliedenhancements.devices.client;

import java.util.ArrayList;
import java.util.List;
import appeng.client.gui.Icon;
import appeng.client.gui.widgets.IconButton;
import com.appliedenhancements.devices.TransferMenu;
import com.appliedenhancements.devices.TransferSettings;
import com.appliedenhancements.devices.interfaceblock.EnhancedInterfaceMenu;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

final class TransferButtons {
    private TransferButtons() {}

    static Component label(String key, Object... args) {
        return Component.translatable("gui.appliedenhancements.transfer." + key, args);
    }

    static IconButton panel(TransferMenu menu, TransferPanel.Page page) {
        var title = page.title(menu);
        var button = new IconButton(ignored -> Minecraft.getInstance().pushGuiLayer(new TransferPanel(menu, page))) {
            @Override
            protected Icon getIcon() {
                if (page == TransferPanel.Page.EXTRACT && menu.transferValues().inputs() == 0) return Icon.FILTER_ON_EXTRACT_DISABLED;
                return page.icon;
            }

            @Override
            public List<Component> getTooltipMessage() {
                if (page == TransferPanel.Page.EXTRACT) return List.of(title, label("choose_inputs"));
                if (page == TransferPanel.Page.AMOUNT) {
                    return List.of(title, Component.literal(Long.toString(menu.transferValues().transferLimit())));
                }
                var lines = new ArrayList<Component>();
                lines.add(title);
                if (menu.kind() != TransferSettings.Kind.EXPORT) lines.add(status(menu, true));
                if (menu.kind() != TransferSettings.Kind.IMPORT) lines.add(status(menu, false));
                return lines;
            }
        };
        button.setMessage(title);
        return button;
    }

    private static Component status(TransferMenu menu, boolean input) {
        var settings = menu.transferValues();
        var direction = label(input ? "input" : "output");
        if (menu instanceof EnhancedInterfaceMenu iface) {
            if ((input ? settings.inputs() : iface.outputFaces) == 0) return label("status", direction, label("no_face"));
        }
        boolean active = (menu.activity() & (input ? 1 : 2)) != 0;
        int probe = input ? settings.inputProbe() : settings.outputProbe();
        int work = input ? settings.inputWork() : settings.outputWork();
        return label("status", direction, label(active ? "working" : "probing", active ? work : probe));
    }
}
