package com.appliedenhancements.tnt;

import com.appliedenhancements.AppliedEnhancements;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.registries.RegistryObject;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.registries.DeferredRegister;

import java.util.List;

public final class GiantTnt {
    private static final String ID = "giant_tnt";
    private static final String PREFIX = "gui.appliedenhancements.giant_tnt.";
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(Registries.BLOCK, AppliedEnhancements.MODID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, AppliedEnhancements.MODID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, AppliedEnhancements.MODID);
    private static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, AppliedEnhancements.MODID);

    static final RegistryObject<GiantTntBlock> BLOCK = BLOCKS.register(ID,
            () -> new GiantTntBlock(BlockBehaviour.Properties.of().mapColor(MapColor.FIRE).instabreak()
                    .sound(SoundType.GRASS).noOcclusion().pushReaction(PushReaction.BLOCK)
                    .isRedstoneConductor((state, level, pos) -> false)));
    static final RegistryObject<GiantTntPartBlock> PART = BLOCKS.register("giant_tnt_part",
            () -> new GiantTntPartBlock(BlockBehaviour.Properties.of().instabreak().sound(SoundType.GRASS)
                    .noOcclusion().noLootTable().pushReaction(PushReaction.BLOCK)
                    .isRedstoneConductor((state, level, pos) -> false)));
    public static final RegistryObject<BlockEntityType<GiantTntBlockEntity>> BLOCK_ENTITY =
            BLOCK_ENTITIES.register(ID, () -> BlockEntityType.Builder.of(GiantTntBlockEntity::new, BLOCK.get()).build(null));
    public static final RegistryObject<MenuType<GiantTntMenu>> MENU =
            MENUS.register(ID, () -> IForgeMenuType.create((id, inventory, data) ->
                    new GiantTntMenu(id, data.readBlockPos(), null, data.readVarInt(), data.readBoolean())));
    public static final RegistryObject<BlockItem> ITEM;

    static {
        ITEM = ITEMS.register(ID, () -> new BlockItem(BLOCK.get(), new Item.Properties()) {
            @Override
            public void appendHoverText(ItemStack stack, net.minecraft.world.level.Level level, List<Component> tooltip, TooltipFlag flag) {
                tooltip.add(CONFIGURE_FIRST.copy().withStyle(ChatFormatting.GRAY));
                tooltip.add(NO_DROPS);
            }
        });
    }

    static final Component TITLE = Component.translatable("block.appliedenhancements.giant_tnt");
    static final Component CONFIGURE_FIRST = Component.translatable(PREFIX + "configure_first");
    private static final Component NO_DROPS = Component.translatable(PREFIX + "no_drops").withStyle(ChatFormatting.GRAY);

    public static BoundingBox blastBounds(LevelHeightAccessor level, BlockPos center, int sizeX, int sizeY, int sizeZ) {
        int x = center.getX() - sizeX / 2;
        int y = center.getY() - sizeY / 2;
        int z = center.getZ() - sizeZ / 2;
        return new BoundingBox(x, Math.max(y, level.getMinBuildHeight()), z,
                x + sizeX - 1, Math.min(y + sizeY, level.getMaxBuildHeight()) - 1, z + sizeZ - 1);
    }

    public static AABB modelBounds(BlockPos pos) {
        return new AABB(-0.5, 0, -0.5, 1.5, 2, 1.5).move(pos);
    }

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        BLOCK_ENTITIES.register(bus);
        ITEMS.register(bus);
        MENUS.register(bus);
        MinecraftForge.EVENT_BUS.addListener(GiantTntBlast::suppressDrop);
    }

    private GiantTnt() {
    }
}
