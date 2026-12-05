package com.appliedenhancements.tnt;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArraySet;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

public final class GiantTntBlockEntity extends BlockEntity {
    private static final int FUSE_TICKS = 80;
    private int x = GiantTntMenu.MIN_SIZE;
    private int y = GiantTntMenu.MIN_SIZE;
    private int z = GiantTntMenu.MIN_SIZE;
    private final Set<UUID> previewPlayers = new CopyOnWriteArraySet<>();
    private @Nullable UUID configurator;
    private @Nullable UUID actor;
    private int fuse = -1;
    private int cursor;

    GiantTntBlockEntity(BlockPos pos, BlockState state) {
        super(GiantTnt.BLOCK_ENTITY.get(), pos, state);
    }

    @Override
    public net.minecraft.world.phys.AABB getRenderBoundingBox() {
        return previewPlayers.isEmpty() ? GiantTnt.modelBounds(worldPosition) : INFINITE_EXTENT_AABB;
    }

    public int sizeX() { return x; }
    public int sizeY() { return y; }
    public int sizeZ() { return z; }
    public boolean isPreviewing(UUID player) { return previewPlayers.contains(player); }

    void setPreview(UUID player, boolean enabled) {
        if (enabled ? previewPlayers.add(player) : previewPlayers.remove(player)) {
            setChanged();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }
    @Nullable UUID configurator() { return configurator; }
    public boolean isPrimed() { return getBlockState().getValue(GiantTntBlock.PRIMED); }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel server) {
            // Older saves only have the base. Install the missing parts after the chunk is ready.
            server.scheduleTick(worldPosition, getBlockState().getBlock(), 1);
        }
    }

    static void animateFuse(Level level, BlockPos pos, BlockState state, GiantTntBlockEntity bomb) {
        if (level.getGameTime() % 2 != 0) return;
        double x = pos.getX() + 0.5;
        double y = pos.getY() + 2.05;
        double z = pos.getZ() + 0.5;
        level.addParticle(ParticleTypes.SMOKE, x, y, z, 0, 0.035, 0);
        level.addParticle(ParticleTypes.SMALL_FLAME, x, y, z,
                (level.random.nextDouble() - 0.5) * 0.08, 0.045, (level.random.nextDouble() - 0.5) * 0.08);
    }

    void configure(int x, int y, int z, UUID configurator) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.configurator = configurator;
        setChanged();
        if (!previewPlayers.isEmpty()) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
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
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        writePreviewData(tag);
        if (configurator != null) tag.putUUID("Configurator", configurator);
        if (actor != null) tag.putUUID("Actor", actor);
        tag.putInt("Fuse", fuse);
        tag.putInt("Cursor", cursor);
    }

    private void writePreviewData(CompoundTag tag) {
        tag.putInt("SizeX", x);
        tag.putInt("SizeY", y);
        tag.putInt("SizeZ", z);
        if (!previewPlayers.isEmpty()) {
            var viewers = new ListTag();
            for (var player : previewPlayers) viewers.add(NbtUtils.createUUID(player));
            tag.put("PreviewPlayers", viewers);
        }
    }

    @Override
    public CompoundTag getUpdateTag() {
        var tag = new CompoundTag();
        writePreviewData(tag);
        return tag;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        x = clampSize(tag.getInt("SizeX"));
        y = clampSize(tag.getInt("SizeY"));
        z = clampSize(tag.getInt("SizeZ"));
        previewPlayers.clear();
        var viewers = tag.getList("PreviewPlayers", Tag.TAG_INT_ARRAY);
        for (int i = 0; i < viewers.size(); i++) {
            if (viewers.getIntArray(i).length == 4) previewPlayers.add(NbtUtils.loadUUID(viewers.get(i)));
        }
        if (level != null && level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
        configurator = tag.hasUUID("Configurator") ? tag.getUUID("Configurator") : null;
        actor = tag.hasUUID("Actor") ? tag.getUUID("Actor") : null;
        fuse = tag.contains("Fuse") ? Mth.clamp(tag.getInt("Fuse"), -1, FUSE_TICKS) : -1;
        cursor = Math.max(0, tag.getInt("Cursor"));
    }

    private static int clampSize(int size) {
        return Mth.clamp(size, GiantTntMenu.MIN_SIZE, GiantTntMenu.MAX_SIZE);
    }
}
