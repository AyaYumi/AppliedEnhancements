package com.appliedenhancements.devices;

import appeng.menu.AEBaseMenu;
import appeng.menu.implementations.MenuTypeBuilder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.MenuType;

public interface DeviceMenuRegistration<M extends AEBaseMenu> {
    MenuType<M> appliedenhancements$build(ResourceLocation id);

    @SuppressWarnings("unchecked")
    static <M extends AEBaseMenu> MenuType<M> build(MenuTypeBuilder<M, ?> builder, ResourceLocation id) {
        return ((DeviceMenuRegistration<M>) (Object) builder).appliedenhancements$build(id);
    }
}
