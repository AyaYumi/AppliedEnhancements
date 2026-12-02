package com.appliedenhancements.tnt;

import com.appliedenhancements.AppliedEnhancements;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.List;

public final class GiantTnt {
    private static final String ID = "giant_tnt";
    private static final String PREFIX = "gui.appliedenhancements.giant_tnt.";
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(AppliedEnhancements.MODID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(AppliedEnhancements.MODID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, AppliedEnhancements.MODID);
    private static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, AppliedEnhancements.MODID);

    private static final DeferredBlock<GiantTntBlock> BLOCK = BLOCKS.register(ID,
            () -> new GiantTntBlock(BlockBehaviour.Properties.of().mapColor(MapColor.FIRE).instabreak()
                    .sound(SoundType.GRASS).noOcclusion().pushReaction(PushReaction.BLOCK)
                    .isRedstoneConductor((state, level, pos) -> false)));
    static final DeferredHolder<BlockEntityType<?>, BlockEntityType<GiantTntBlockEntity>> BLOCK_ENTITY =
            BLOCK_ENTITIES.register(ID, () -> BlockEntityType.Builder.of(GiantTntBlockEntity::new, BLOCK.get()).build(null));
    public static final DeferredHolder<MenuType<?>, MenuType<GiantTntMenu>> MENU =
            MENUS.register(ID, () -> new MenuType<>((id, inventory) -> new GiantTntMenu(id, null), FeatureFlags.DEFAULT_FLAGS));

    static {
        ITEMS.register(ID, () -> new BlockItem(BLOCK.get(), new Item.Properties()) {
            @Override
            public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
                tooltip.add(CONFIGURE_FIRST.copy().withStyle(ChatFormatting.GRAY));
                tooltip.add(NO_DROPS);
            }
        });
    }

    static final Component TITLE = Component.translatable("block.appliedenhancements.giant_tnt");
    static final Component CONFIGURE_FIRST = Component.translatable(PREFIX + "configure_first");
    private static final Component NO_DROPS = Component.translatable(PREFIX + "no_drops").withStyle(ChatFormatting.GRAY);

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        BLOCK_ENTITIES.register(bus);
        ITEMS.register(bus);
        MENUS.register(bus);
        NeoForge.EVENT_BUS.addListener(GiantTntBlast::suppressDrop);
    }

    private GiantTnt() {
    }
}
