package com.appliedenhancements.tnt;

import java.util.ArrayList;
import java.util.HashSet;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.GameMasterBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

final class GiantTntBlast {
    private static final int SCAN_BUDGET = 32_768;
    private static final int PERMISSION_CHECK_BUDGET = 4_096;
    private static final ThreadLocal<ServerLevel> CLEARING = new ThreadLocal<>();
    private static final int BREAK_FLAGS = Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS;

    private GiantTntBlast() {
    }

    private static void playEffect(ServerLevel level, BlockPos center) {
        level.playSound(null, center, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 4, 0.7F);
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, center.getX() + 0.5, center.getY() + 1.0,
                center.getZ() + 0.5, 1, 0, 0, 0, 0);
    }

    static boolean mayBreak(ServerLevel level, BlockPos pos, BlockState state, ServerPlayer player) {
        if (player.serverLevel() != level || !player.isAlive() || player.isSpectator() || !level.mayInteract(player, pos)
                || player.blockActionRestricted(level, pos, player.gameMode.getGameModeForPlayer())
                || state.getBlock() instanceof GameMasterBlock && !player.canUseGameMasterBlocks()) {
            return false;
        }
        // This is a no-loot bulk break, but claim mods must be able to veto every affected block.
        return !NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, pos.immutable(), state, player)).isCanceled();
    }

    /** Returns the next scan index, or -1 when finished or vetoed. */
    static int clear(ServerLevel level, BlockPos center, GiantTntBlockEntity bomb, int cursor, ServerPlayer actor) {
        int sizeX = bomb.sizeX();
        int sizeY = bomb.sizeY();
        int sizeZ = bomb.sizeZ();
        double x = center.getX() + 0.5;
        double y = center.getY() + 0.5;
        double z = center.getZ() + 0.5;
        float radius = Math.max(sizeX, Math.max(sizeY, sizeZ)) / 2.0F;
        // Use a TNT source for policy listeners that distinguish TNT from other explosions.
        // It is never spawned, and the vanilla damage, fire and drop routines are not run.
        var source = new PrimedTnt(level, x, y, z, actor);
        var explosion = new Explosion(level, source, x, y, z, radius, false, Explosion.BlockInteraction.DESTROY);
        if (EventHooks.onExplosionStart(level, explosion) || bomb.isRemoved()) return -1;
        if (cursor == 0) playEffect(level, center);

        int minX = center.getX() - sizeX / 2;
        int minY = center.getY() - sizeY / 2;
        int minZ = center.getZ() - sizeZ / 2;
        int bottom = Math.max(minY, level.getMinBuildHeight());
        int height = Math.min(minY + sizeY, level.getMaxBuildHeight()) - bottom;
        int end = sizeX * height * sizeZ;
        int scanEnd = cursor + Math.min(SCAN_BUDGET, Math.max(0, end - cursor));
        var candidates = new ArrayList<BlockPos>();
        int previousColumn = -1;
        LevelChunk chunk = null;
        BlockPos.MutableBlockPos target = new BlockPos.MutableBlockPos();
        for (; cursor < scanEnd && candidates.size() < PERMISSION_CHECK_BUDGET; cursor++) {
            int column = cursor / height;
            target.set(minX + column % sizeX, bottom + cursor % height, minZ + column / sizeX);
            if (column != previousColumn) {
                previousColumn = column;
                chunk = level.getWorldBorder().isWithinBounds(target)
                        ? level.getChunkSource().getChunkNow(target.getX() >> 4, target.getZ() >> 4)
                        : null;
            }
            if (chunk == null || target.equals(center)) {
                continue;
            }
            BlockState state = chunk.getBlockState(target);
            if (!state.isAir() && state.getDestroySpeed(level, target) >= 0) {
                candidates.add(target.immutable());
            }
        }
        boolean finished = cursor >= end;
        if (finished) candidates.add(center);
        if (!candidates.isEmpty()) {
            explosion.clearToBlow();
            explosion.getToBlow().addAll(candidates);
            EventHooks.onExplosionDetonate(level, explosion, new ArrayList<>(), radius * 2.0);
            var allowed = new HashSet<>(explosion.getToBlow());
            // Listeners may veto targets, but cannot add unloaded or out-of-range blocks.
            for (var pos : candidates) {
                if (bomb.isRemoved()) return -1;
                if (!allowed.contains(pos) || !level.getWorldBorder().isWithinBounds(pos)) continue;
                chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
                if (chunk == null) continue;
                var state = chunk.getBlockState(pos);
                if (!state.isAir() && state.getDestroySpeed(level, pos) >= 0 && mayBreak(level, pos, state, actor)
                        && !bomb.isRemoved() && chunk.getBlockState(pos) == state) {
                    removeWithoutDrops(level, pos);
                }
            }
        }
        return finished ? -1 : cursor;
    }

    private static void removeWithoutDrops(ServerLevel level, BlockPos pos) {
        ServerLevel previousLevel = CLEARING.get();
        CLEARING.set(level);
        try {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), BREAK_FLAGS);
        } finally {
            if (previousLevel == null) {
                CLEARING.remove();
            } else {
                CLEARING.set(previousLevel);
            }
        }
    }

    // Some blocks spawn their inventory from onRemove even when ordinary block loot is suppressed.
    static void suppressDrop(EntityJoinLevelEvent event) {
        if (!event.loadedFromDisk() && (event.getEntity() instanceof ItemEntity || event.getEntity() instanceof ExperienceOrb)
                && event.getLevel() == CLEARING.get()) {
            event.setCanceled(true);
        }
    }
}
