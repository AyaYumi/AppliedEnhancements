package com.appliedenhancements.mixin;

import appeng.api.networking.security.IActionHost;
import appeng.menu.AEBaseMenu;
import appeng.menu.me.crafting.CraftAmountMenu;
import appeng.menu.me.crafting.CraftConfirmMenu;
import com.appliedenhancements.ae2.GridPlanningMenu;
import com.appliedenhancements.api.AelisPlannerControlApi;
import com.appliedenhancements.network.GridPlanningMenuPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = AEBaseMenu.class, remap = false)
public abstract class GridPlanningMenuMixin implements GridPlanningMenu {
    @Unique private Boolean aelis$canPlan;
    @Unique private long aelis$nextGridSyncTick;

    @Inject(method = "broadcastChanges", at = @At("RETURN"))
    private void aelis$syncGridEligibility(CallbackInfo ci) {
        var menu = (AEBaseMenu) (Object) this;
        if (!(menu instanceof CraftAmountMenu || menu instanceof CraftConfirmMenu)
                || !(menu.getPlayer() instanceof ServerPlayer player) || player.containerMenu != menu) return;
        long tick = player.serverLevel().getGameTime();
        if (tick < aelis$nextGridSyncTick) return;
        aelis$nextGridSyncTick = tick + 5;
        if (!player.connection.hasChannel(GridPlanningMenuPayload.TYPE)) return;
        boolean enabled = GridPlanningMenu.enabled(menu);
        if (aelis$canPlan == null || enabled != aelis$canPlan) {
            aelis$canPlan = enabled;
            PacketDistributor.sendToPlayer(player, new GridPlanningMenuPayload(menu.containerId, enabled));
        }
    }

    @Override public boolean appliedenhancements$canPlan() {
        var menu = (AEBaseMenu) (Object) this;
        if (menu.isClientSide()) return aelis$canPlan != null ? aelis$canPlan : AelisPlannerControlApi.isEnabled(null);
        var node = menu.getTarget() instanceof IActionHost host ? host.getActionableNode() : null;
        return AelisPlannerControlApi.isEnabled(node == null ? null : node.getGrid());
    }
    @Override public void appliedenhancements$setCanPlan(boolean enabled) { aelis$canPlan = enabled; }
}
