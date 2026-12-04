package com.appliedenhancements.tnt;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

public final class GiantTntMenu extends AbstractContainerMenu {
    public static final int MIN_SIZE = 16;
    public static final int MAX_SIZE = 80;
    private static final int AXIS_BITS = 7;
    private static final int AXIS_MASK = (1 << AXIS_BITS) - 1;

    private final BlockPos center;
    private final @Nullable GiantTntBlockEntity bomb;
    private final int initialSize;
    private boolean preview;

    GiantTntMenu(int id, BlockPos center, @Nullable GiantTntBlockEntity bomb, int initialSize, boolean preview) {
        super(GiantTnt.MENU.get(), id);
        this.center = center;
        this.bomb = bomb;
        this.initialSize = initialSize;
        this.preview = preview;
    }

    public BlockPos center() { return center; }
    public int xSize() { return initialSize & AXIS_MASK; }
    public int ySize() { return (initialSize >>> AXIS_BITS) & AXIS_MASK; }
    public int zSize() { return initialSize >>> (2 * AXIS_BITS); }
    public boolean previewEnabled() { return preview; }

    public static int packSize(int xSize, int ySize, int zSize) {
        return xSize | (ySize << AXIS_BITS) | (zSize << (2 * AXIS_BITS));
    }

    static boolean validSize(int size) {
        return size >= MIN_SIZE && size <= MAX_SIZE;
    }

    @Override
    public boolean clickMenuButton(Player player, int button) {
        if (button == 0 || button == 1) {
            if (!stillValid(player)) return false;
            preview = button == 1;
            if (bomb != null) bomb.setPreview(player.getUUID(), preview);
            return true;
        }
        int xSize = button & AXIS_MASK;
        int ySize = (button >>> AXIS_BITS) & AXIS_MASK;
        int zSize = button >>> (2 * AXIS_BITS);
        if (bomb == null || !(player instanceof ServerPlayer serverPlayer) || !stillValid(player)
                || !validSize(xSize) || !validSize(ySize) || !validSize(zSize)) {
            return false;
        }
        if (button == initialSize && bomb.configurator() != null) return true;
        if (!GiantTntBlast.mayBreak(serverPlayer.serverLevel(), center, bomb.getBlockState(), serverPlayer)
                || bomb.isRemoved()) return false;
        bomb.configure(xSize, ySize, zSize, player.getUUID());
        return true;
    }

    @Override
    public boolean stillValid(Player player) {
        return bomb == null || (!bomb.isRemoved() && !bomb.isPrimed() && bomb.getLevel() == player.level()
                && GiantTnt.modelBounds(center).distanceToSqr(player.getEyePosition()) <= Mth.square(player.blockInteractionRange())
                && player.level().mayInteract(player, center));
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slot) {
        return ItemStack.EMPTY;
    }
}
