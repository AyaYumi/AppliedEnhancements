package com.appliedenhancements.tnt;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

final class GiantTntBlast {
    private static final int SCAN_BUDGET = 32_768;
    private static final int BREAK_BUDGET = 4_096;
    private static final ThreadLocal<ServerLevel> CLEARING = new ThreadLocal<>();
    private static final int BREAK_FLAGS = Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS;

    private GiantTntBlast() {
    }

    static void playEffect(ServerLevel level, BlockPos center) {
        level.playSound(null, center, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 4, 0.7F);
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, center.getX() + 0.5, center.getY() + 1.0,
                center.getZ() + 0.5, 1, 0, 0, 0, 0);
    }

    static int clear(ServerLevel level, BlockPos center, int sizeX, int sizeY, int sizeZ, int cursor) {
        int minX = center.getX() - sizeX / 2;
        int minY = center.getY() - sizeY / 2;
        int minZ = center.getZ() - sizeZ / 2;
        int bottom = Math.max(minY, level.getMinBuildHeight());
        int height = Math.min(minY + sizeY, level.getMaxBuildHeight()) - bottom;
        int end = sizeX * height * sizeZ;
        int scanEnd = Math.min(end, cursor + SCAN_BUDGET);
        int broken = 0;
        int previousColumn = -1;
        LevelChunk chunk = null;
        BlockPos.MutableBlockPos target = new BlockPos.MutableBlockPos();
        BlockState air = Blocks.AIR.defaultBlockState();
        ServerLevel previousLevel = CLEARING.get();
        CLEARING.set(level);
        try {
            for (; cursor < scanEnd && broken < BREAK_BUDGET; cursor++) {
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
                if (!state.isAir() && state.getDestroySpeed(level, target) >= 0 && level.setBlock(target, air, BREAK_FLAGS)) {
                    broken++;
                }
            }
            if (cursor >= end) {
                level.setBlock(center, air, BREAK_FLAGS);
            }
        } finally {
            if (previousLevel == null) {
                CLEARING.remove();
            } else {
                CLEARING.set(previousLevel);
            }
        }
        return cursor;
    }

    // Some blocks spawn their inventory from onRemove even when ordinary block loot is suppressed.
    static void suppressDrop(EntityJoinLevelEvent event) {
        if (!event.loadedFromDisk() && (event.getEntity() instanceof ItemEntity || event.getEntity() instanceof ExperienceOrb)
                && event.getLevel() == CLEARING.get()) {
            event.setCanceled(true);
        }
    }
}
