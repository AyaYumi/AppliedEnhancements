package com.appliedenhancements.tnt;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.item.ItemStack;

public final class GiantTntMenu extends AbstractContainerMenu {
    public static final int MIN_SIZE = 16;
    public static final int MAX_SIZE = 80;
    private static final int AXIS_BITS = 7;
    private static final int AXIS_MASK = (1 << AXIS_BITS) - 1;

    private final GiantTntBlockEntity bomb;
    private final DataSlot x = addDataSlot(DataSlot.standalone());
    private final DataSlot y = addDataSlot(DataSlot.standalone());
    private final DataSlot z = addDataSlot(DataSlot.standalone());

    GiantTntMenu(int id, GiantTntBlockEntity bomb) {
        super(GiantTnt.MENU.get(), id);
        this.bomb = bomb;
        if (bomb != null) {
            x.set(bomb.sizeX());
            y.set(bomb.sizeY());
            z.set(bomb.sizeZ());
        }
    }

    public int xSize() { return x.get(); }
    public int ySize() { return y.get(); }
    public int zSize() { return z.get(); }

    public static int saveButton(int xSize, int ySize, int zSize) {
        return xSize | (ySize << AXIS_BITS) | (zSize << (2 * AXIS_BITS));
    }

    static boolean validSize(int size) {
        return size >= MIN_SIZE && size <= MAX_SIZE;
    }

    @Override
    public boolean clickMenuButton(Player player, int button) {
        int xSize = button & AXIS_MASK;
        int ySize = (button >>> AXIS_BITS) & AXIS_MASK;
        int zSize = button >>> (2 * AXIS_BITS);
        if (bomb == null || !(player instanceof ServerPlayer serverPlayer) || !stillValid(player)
                || !validSize(xSize) || !validSize(ySize) || !validSize(zSize)
                || !GiantTntBlast.mayBreak(serverPlayer.serverLevel(), bomb.getBlockPos(), bomb.getBlockState(), serverPlayer)
                || bomb.isRemoved()) {
            return false;
        }
        bomb.configure(xSize, ySize, zSize, player.getUUID());
        x.set(xSize);
        y.set(ySize);
        z.set(zSize);
        return true;
    }

    @Override
    public boolean stillValid(Player player) {
        return bomb == null || (!bomb.isRemoved() && !bomb.isPrimed() && bomb.getLevel() == player.level()
                && player.canInteractWithBlock(bomb.getBlockPos(), 0) && player.level().mayInteract(player, bomb.getBlockPos()));
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slot) {
        return ItemStack.EMPTY;
    }
}
