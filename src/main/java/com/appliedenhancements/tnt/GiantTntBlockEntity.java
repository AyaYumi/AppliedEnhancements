package com.appliedenhancements.tnt;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

final class GiantTntBlockEntity extends BlockEntity {
    private static final int FUSE_TICKS = 80;
    private int x = GiantTntMenu.MIN_SIZE;
    private int y = GiantTntMenu.MIN_SIZE;
    private int z = GiantTntMenu.MIN_SIZE;
    private boolean configured;
    private int fuse = -1;
    private int cursor;

    GiantTntBlockEntity(BlockPos pos, BlockState state) {
        super(GiantTnt.BLOCK_ENTITY.get(), pos, state);
    }

    int sizeX() { return x; }
    int sizeY() { return y; }
    int sizeZ() { return z; }
    boolean isConfigured() { return configured; }
    boolean isPrimed() { return getBlockState().getValue(GiantTntBlock.PRIMED); }

    void configure(int x, int y, int z) {
        this.x = x;
        this.y = y;
        this.z = z;
        configured = true;
        setChanged();
    }

    void lightFuse() {
        fuse = FUSE_TICKS;
        cursor = 0;
        setChanged();
    }

    static void tick(Level level, BlockPos pos, BlockState state, GiantTntBlockEntity bomb) {
        ServerLevel server = (ServerLevel) level;
        if (!bomb.configured || bomb.fuse < 0) {
            level.setBlock(pos, state.setValue(GiantTntBlock.PRIMED, false), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            return;
        }
        if (bomb.fuse > 0) {
            bomb.fuse--;
            if (bomb.fuse == 0) {
                GiantTntBlast.playEffect(server, pos);
            }
        }
        if (bomb.fuse == 0) {
            bomb.cursor = GiantTntBlast.clear(server, pos, bomb.x, bomb.y, bomb.z, bomb.cursor);
        }
        if (!bomb.isRemoved()) {
            level.blockEntityChanged(pos);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("SizeX", x);
        tag.putInt("SizeY", y);
        tag.putInt("SizeZ", z);
        tag.putBoolean("Configured", configured);
        tag.putInt("Fuse", fuse);
        tag.putInt("Cursor", cursor);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        x = clampSize(tag.getInt("SizeX"));
        y = clampSize(tag.getInt("SizeY"));
        z = clampSize(tag.getInt("SizeZ"));
        configured = tag.getBoolean("Configured");
        fuse = tag.contains("Fuse") ? Mth.clamp(tag.getInt("Fuse"), -1, FUSE_TICKS) : -1;
        cursor = Math.max(0, tag.getInt("Cursor"));
    }

    private static int clampSize(int size) {
        return Mth.clamp(size, GiantTntMenu.MIN_SIZE, GiantTntMenu.MAX_SIZE);
    }
}
