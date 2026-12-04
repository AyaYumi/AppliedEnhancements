package com.appliedenhancements.tnt;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

final class GiantTntBlock extends BaseEntityBlock {
    private static final MapCodec<GiantTntBlock> CODEC = simpleCodec(GiantTntBlock::new);
    private static final BooleanProperty POWERED = BlockStateProperties.POWERED;
    static final BooleanProperty PRIMED = BooleanProperty.create("primed");

    GiantTntBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(POWERED, false).setValue(PRIMED, false));
    }

    @Override
    protected MapCodec<GiantTntBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(POWERED, PRIMED);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return state.getValue(PRIMED) ? RenderShape.ENTITYBLOCK_ANIMATED : RenderShape.MODEL;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new GiantTntBlockEntity(pos, state);
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        return GiantTntPartBlock.canPlace(context) ? super.getStateForPlacement(context) : null;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide) GiantTntPartBlock.install(level, pos, true);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        super.onRemove(state, level, pos, next, moving);
        if (!state.is(next.getBlock()) && !level.isClientSide) GiantTntPartBlock.remove(level, pos);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return state.getValue(PRIMED)
                ? createTickerHelper(type, GiantTnt.BLOCK_ENTITY.get(),
                        level.isClientSide ? GiantTntBlockEntity::animateFuse : GiantTntBlockEntity::tick)
                : null;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!state.getValue(PRIMED) && player instanceof ServerPlayer serverPlayer
                && level.getBlockEntity(pos) instanceof GiantTntBlockEntity bomb) {
            int size = GiantTntMenu.packSize(bomb.sizeX(), bomb.sizeY(), bomb.sizeZ());
            boolean preview = bomb.isPreviewing(player.getUUID());
            serverPlayer.openMenu(new SimpleMenuProvider((id, inventory, opener) ->
                    new GiantTntMenu(id, pos, bomb, size, preview), GiantTnt.TITLE), buf -> {
                        buf.writeBlockPos(pos);
                        buf.writeVarInt(size);
                        buf.writeBoolean(preview);
                    });
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (!stack.is(Items.FLINT_AND_STEEL)) {
            return hand == InteractionHand.MAIN_HAND && stack.isEmpty() && player.getOffhandItem().is(Items.FLINT_AND_STEEL)
                    ? ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION
                    : ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (player instanceof ServerPlayer serverPlayer && level instanceof ServerLevel server
                && prime(server, pos, state, serverPlayer)) {
            stack.hurtAndBreak(1, player, LivingEntity.getSlotForHand(hand));
            player.awardStat(Stats.ITEM_USED.get(Items.FLINT_AND_STEEL));
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean isMoving) {
        if (!state.is(oldState.getBlock()) && !level.isClientSide && level.hasNeighborSignal(pos)) {
            // Chunk placement calls onPlace before it creates this block's entity.
            level.scheduleTick(pos, this, 1);
        }
    }

    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        GiantTntPartBlock.install(level, pos, false);
        updatePower(state, level, pos);
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighbor, BlockPos fromPos, boolean isMoving) {
        if (level instanceof ServerLevel server) {
            updatePower(state, server, pos);
        }
    }

    static void updatePower(BlockState state, ServerLevel level, BlockPos pos) {
        if (state.getValue(PRIMED) || !(level.getBlockEntity(pos) instanceof GiantTntBlockEntity)) {
            return;
        }
        boolean powered = GiantTntPartBlock.hasSignal(level, pos);
        if (powered != state.getValue(POWERED)) {
            BlockState updated = state.setValue(POWERED, powered);
            level.setBlock(pos, updated, UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE);
            if (powered) {
                prime(level, pos, updated, null);
            }
        }
    }

    private static boolean prime(ServerLevel level, BlockPos pos, BlockState state, @Nullable ServerPlayer igniter) {
        if (state.getValue(PRIMED) || !(level.getBlockEntity(pos) instanceof GiantTntBlockEntity bomb)) {
            return false;
        }
        var configurator = bomb.configurator();
        if (configurator == null) {
            if (igniter != null) {
                igniter.displayClientMessage(GiantTnt.CONFIGURE_FIRST, true);
            } else {
                for (ServerPlayer player : level.players()) {
                    if (pos.closerToCenterThan(player.position(), 16)) {
                        player.displayClientMessage(GiantTnt.CONFIGURE_FIRST, true);
                    }
                }
            }
            return false;
        }
        var actor = level.getServer().getPlayerList().getPlayer(igniter != null ? igniter.getUUID() : configurator);
        if (actor == null || igniter != null && actor != igniter
                || !GiantTntBlast.mayBreak(level, pos, state, actor) || bomb.isRemoved()) {
            return false;
        }
        bomb.lightFuse(actor.getUUID());
        level.setBlock(pos, state.setValue(PRIMED, true), UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE);
        level.playSound(null, pos, SoundEvents.TNT_PRIMED, SoundSource.BLOCKS, 1, 1);
        return true;
    }
}
