package com.appliedenhancements.tnt;

import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

final class GiantTntBlockEntity extends BlockEntity {
    private static final int FUSE_TICKS = 80;
    private int x = GiantTntMenu.MIN_SIZE;
    private int y = GiantTntMenu.MIN_SIZE;
    private int z = GiantTntMenu.MIN_SIZE;
    private @Nullable UUID configurator;
    private @Nullable UUID actor;
    private int fuse = -1;
    private int cursor;

    GiantTntBlockEntity(BlockPos pos, BlockState state) {
        super(GiantTnt.BLOCK_ENTITY.get(), pos, state);
    }

    int sizeX() { return x; }
    int sizeY() { return y; }
    int sizeZ() { return z; }
    @Nullable UUID configurator() { return configurator; }
    boolean isPrimed() { return getBlockState().getValue(GiantTntBlock.PRIMED); }

    void configure(int x, int y, int z, UUID configurator) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.configurator = configurator;
        setChanged();
    }

    void lightFuse(UUID actor) {
        this.actor = actor;
        fuse = FUSE_TICKS;
        cursor = 0;
        setChanged();
    }

    static void tick(Level level, BlockPos pos, BlockState state, GiantTntBlockEntity bomb) {
        ServerLevel server = (ServerLevel) level;
        if (bomb.configurator == null || bomb.actor == null || bomb.fuse < 0) {
            level.setBlock(pos, state.setValue(GiantTntBlock.PRIMED, false), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            return;
        }
        var player = server.getServer().getPlayerList().getPlayer(bomb.actor);
        if (player == null || player.serverLevel() != server || !player.isAlive() || player.isSpectator()) {
            return; // Do not substitute a fake player or its permissions while the acting player is away.
        }
        if (bomb.fuse > 0) bomb.fuse--;
        if (bomb.fuse == 0) {
            int next = GiantTntBlast.mayBreak(server, pos, state, player) && !bomb.isRemoved()
                    ? GiantTntBlast.clear(server, pos, bomb, bomb.cursor, player) : -1;
            if (next < 0 && !bomb.isRemoved()) {
                // The rules may veto all destruction or protect the TNT block itself.
                bomb.actor = null;
                bomb.fuse = -1;
                bomb.cursor = 0;
                level.setBlock(pos, bomb.getBlockState().setValue(GiantTntBlock.PRIMED, false),
                        Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            } else if (next >= 0) {
                bomb.cursor = next;
            }
        }
        if (!bomb.isRemoved()) {
            bomb.setChanged();
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("SizeX", x);
        tag.putInt("SizeY", y);
        tag.putInt("SizeZ", z);
        if (configurator != null) tag.putUUID("Configurator", configurator);
        if (actor != null) tag.putUUID("Actor", actor);
        tag.putInt("Fuse", fuse);
        tag.putInt("Cursor", cursor);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        x = clampSize(tag.getInt("SizeX"));
        y = clampSize(tag.getInt("SizeY"));
        z = clampSize(tag.getInt("SizeZ"));
        configurator = tag.hasUUID("Configurator") ? tag.getUUID("Configurator") : null;
        actor = tag.hasUUID("Actor") ? tag.getUUID("Actor") : null;
        fuse = tag.contains("Fuse") ? Mth.clamp(tag.getInt("Fuse"), -1, FUSE_TICKS) : -1;
        cursor = Math.max(0, tag.getInt("Cursor"));
    }

    private static int clampSize(int size) {
        return Mth.clamp(size, GiantTntMenu.MIN_SIZE, GiantTntMenu.MAX_SIZE);
    }
}
