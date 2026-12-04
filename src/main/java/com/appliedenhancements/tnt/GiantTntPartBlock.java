package com.appliedenhancements.tnt;

import java.util.function.BiConsumer;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/** The two-block-wide model overlaps a half block on each side of its base. */
public final class GiantTntPartBlock extends Block {
    private static final IntegerProperty PART = IntegerProperty.create("part", 0, 17);

    GiantTntPartBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(PART);
    }

    private static int index(BlockPos center, BlockPos pos) {
        return (pos.getY() - center.getY()) * 9 + (pos.getZ() - center.getZ() + 1) * 3
                + pos.getX() - center.getX() + 1;
    }

    public static BlockPos center(BlockState state, BlockPos pos) {
        int i = state.getValue(PART);
        return pos.offset(1 - i % 3, -i / 9, 1 - i / 3 % 3);
    }

    private static Iterable<BlockPos> footprint(BlockPos center) {
        return BlockPos.betweenClosed(center.offset(-1, 0, -1), center.offset(1, 1, 1));
    }

    static boolean canPlace(BlockPlaceContext context) {
        var level = context.getLevel();
        var center = context.getClickedPos();
        var player = context.getPlayer();
        var collision = player == null ? CollisionContext.empty() : CollisionContext.of(player);
        for (var pos : footprint(center)) {
            if (pos.equals(center)) continue;
            var state = level.getBlockState(pos);
            if (level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos)
                    || !state.canBeReplaced() || !state.getFluidState().isEmpty()
                    || player != null && (!level.mayInteract(player, pos)
                            || !player.mayUseItemAt(pos, context.getClickedFace(), context.getItemInHand()))
                    || !level.isUnobstructed(partState(center, pos), pos, collision)) return false;
        }
        return true;
    }

    private static BlockState partState(BlockPos center, BlockPos pos) {
        return GiantTnt.PART.get().defaultBlockState().setValue(PART, index(center, pos));
    }

    static void install(Level level, BlockPos center, boolean newPlacement) {
        for (var pos : footprint(center)) {
            if (pos.equals(center) || level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos)) continue;
            var prior = level.getBlockState(pos);
            if (prior.isAir() || newPlacement && prior.canBeReplaced() && prior.getFluidState().isEmpty()) {
                level.setBlock(pos.immutable(), partState(center, pos), Block.UPDATE_ALL);
            }
        }
    }

    static void remove(Level level, BlockPos center) {
        for (var pos : footprint(center)) {
            if (!pos.equals(center) && level.getBlockState(pos) == partState(center, pos)) {
                level.removeBlock(pos.immutable(), false);
            }
        }
    }

    static boolean hasSignal(Level level, BlockPos center) {
        for (var pos : footprint(center)) {
            if ((pos.equals(center) || level.getBlockState(pos) == partState(center, pos))
                    && level.hasNeighborSignal(pos)) return true;
        }
        return false;
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighbor, BlockPos from, boolean moving) {
        if (level instanceof ServerLevel server) {
            var center = center(state, pos);
            var base = level.getBlockState(center);
            if (base.is(GiantTnt.BLOCK.get())) GiantTntBlock.updatePower(base, server, center);
        }
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        super.onRemove(state, level, pos, next, moving);
        if (level instanceof ServerLevel server && !next.is(this)) {
            var center = center(state, pos);
            if (server.getBlockState(center).is(GiantTnt.BLOCK.get())) server.scheduleTick(center, GiantTnt.BLOCK.get(), 1);
        }
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        int i = state.getValue(PART);
        int x = i % 3 - 1;
        int z = i / 3 % 3 - 1;
        return Shapes.box(Math.max(0, -0.5 - x), 0, Math.max(0, -0.5 - z),
                Math.min(1, 1.5 - x), 1, Math.min(1, 1.5 - z));
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Override
    public String getDescriptionId() {
        return GiantTnt.BLOCK.get().getDescriptionId();
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult hit, LevelReader level, BlockPos pos, Player player) {
        return new ItemStack(GiantTnt.ITEM.get());
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        var center = center(state, pos);
        var owner = level.getBlockState(center);
        return owner.is(GiantTnt.BLOCK.get()) && level.mayInteract(player, center)
                ? owner.useWithoutItem(level, player, hit.withPosition(center)) : InteractionResult.PASS;
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
            Player player, InteractionHand hand, BlockHitResult hit) {
        var center = center(state, pos);
        var owner = level.getBlockState(center);
        return owner.is(GiantTnt.BLOCK.get()) && level.mayInteract(player, center)
                ? owner.useItemOn(stack, level, player, hand, hit.withPosition(center)) : ItemInteractionResult.FAIL;
    }

    @Override
    public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player,
            boolean willHarvest, FluidState fluid) {
        if (level.isClientSide) return super.onDestroyedByPlayer(state, level, pos, player, willHarvest, fluid);
        var center = center(state, pos);
        var owner = level.getBlockState(center);
        if (!owner.is(GiantTnt.BLOCK.get())) {
            super.onDestroyedByPlayer(state, level, pos, player, false, fluid);
            return false;
        }
        if (player instanceof ServerPlayer serverPlayer
                && !GiantTntBlast.mayBreak(serverPlayer.serverLevel(), center, owner, serverPlayer)) return false;
        return owner.onDestroyedByPlayer(level, center, player, willHarvest, owner.getFluidState());
    }

    @Override
    public void playerDestroy(Level level, Player player, BlockPos pos, BlockState state,
            @Nullable BlockEntity entity, ItemStack tool) {
        var block = GiantTnt.BLOCK.get();
        block.playerDestroy(level, player, center(state, pos), block.defaultBlockState(), null, tool);
    }

    @Override
    protected void onExplosionHit(BlockState state, Level level, BlockPos pos, Explosion explosion,
            BiConsumer<ItemStack, BlockPos> dropConsumer) {
        // The explosion processes the owning block and its drops once.
    }
}
