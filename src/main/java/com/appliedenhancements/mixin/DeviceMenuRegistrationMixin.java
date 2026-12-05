package com.appliedenhancements.mixin;

import appeng.menu.AEBaseMenu;
import appeng.menu.MenuOpener;
import appeng.menu.implementations.MenuTypeBuilder;
import appeng.menu.locator.MenuLocator;
import com.appliedenhancements.devices.DeviceMenuRegistration;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;
import net.minecraftforge.common.extensions.IForgeMenuType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value = MenuTypeBuilder.class, remap = false)
abstract class DeviceMenuRegistrationMixin<M extends AEBaseMenu> implements DeviceMenuRegistration<M> {
    @Shadow private ResourceLocation id;
    @Shadow private MenuType<M> menuType;
    @Invoker("fromNetwork") protected abstract M appliedenhancements$fromNetwork(int window, Inventory inventory, FriendlyByteBuf buf);
    @Invoker("open") protected abstract boolean appliedenhancements$open(Player player, MenuLocator locator, boolean fromSubMenu);

    @Override
    public MenuType<M> appliedenhancements$build(ResourceLocation id) {
        this.id = id;
        this.menuType = IForgeMenuType.create(this::appliedenhancements$fromNetwork);
        MenuOpener.addOpener(menuType, this::appliedenhancements$open);
        return menuType;
    }
}
