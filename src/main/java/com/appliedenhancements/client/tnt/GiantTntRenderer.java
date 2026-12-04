package com.appliedenhancements.client.tnt;

import appeng.client.render.overlay.OverlayRenderType;
import com.appliedenhancements.tnt.GiantTnt;
import com.appliedenhancements.tnt.GiantTntBlockEntity;
import com.appliedenhancements.tnt.GiantTntPartBlock;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderHighlightEvent;
import net.neoforged.neoforge.client.model.data.ModelData;

public final class GiantTntRenderer implements BlockEntityRenderer<GiantTntBlockEntity> {
    private final BlockRenderDispatcher blocks;

    public GiantTntRenderer(BlockEntityRendererProvider.Context context) {
        blocks = context.getBlockRenderDispatcher();
    }

    @Override
    public void render(GiantTntBlockEntity bomb, float partialTick, PoseStack pose, MultiBufferSource buffers,
            int light, int overlay) {
        if (bomb.isPrimed()) {
            boolean flash = bomb.getLevel().getGameTime() / 5 % 2 == 0;
            pose.pushPose();
            var model = bomb.getBlockState().getBlock().defaultBlockState();
            if (flash) {
                pose.translate(-0.5, 0, -0.5);
                pose.scale(2, 2, 2);
                model = Blocks.WHITE_CONCRETE.defaultBlockState();
            }
            blocks.renderSingleBlock(model, pose, buffers, flash ? LightTexture.FULL_BRIGHT : light,
                    OverlayTexture.NO_OVERLAY, ModelData.EMPTY, null);
            pose.popPose();
        }
        if (showPreview(bomb)) {
            var bounds = previewBounds(bomb);
            var border = bomb.getLevel().getWorldBorder();
            double minX = Math.max(bounds.minX(), Math.ceil(border.getMinX()));
            double minZ = Math.max(bounds.minZ(), Math.ceil(border.getMinZ()));
            double maxX = Math.min(bounds.maxX() + 1, Math.ceil(border.getMaxX()));
            double maxZ = Math.min(bounds.maxZ() + 1, Math.ceil(border.getMaxZ()));
            if (minX >= maxX || minZ >= maxZ) return;
            var pos = bomb.getBlockPos();
            var box = new AABB(minX, bounds.minY(), minZ, maxX, bounds.maxY() + 1, maxZ)
                    .move(-pos.getX(), -pos.getY(), -pos.getZ());
            LevelRenderer.renderLineBox(pose, buffers.getBuffer(OverlayRenderType.getBlockHilightLineOccluded()),
                    box, 1f, 0.55f, 0.17f, 0.28f);
            LevelRenderer.renderLineBox(pose, buffers.getBuffer(OverlayRenderType.getBlockHilightLine()),
                    box, 1f, 0.55f, 0.17f, 1f);
        }
    }

    private static boolean showPreview(GiantTntBlockEntity bomb) {
        var player = Minecraft.getInstance().player;
        return player != null && bomb.isPreviewing(player.getUUID());
    }

    private static BoundingBox previewBounds(GiantTntBlockEntity bomb) {
        if (Minecraft.getInstance().screen instanceof GiantTntScreen screen
                && screen.getMenu().center().equals(bomb.getBlockPos())) {
            return screen.draftBounds();
        }
        return GiantTnt.blastBounds(bomb.getLevel(), bomb.getBlockPos(), bomb.sizeX(), bomb.sizeY(), bomb.sizeZ());
    }

    @Override
    public boolean shouldRenderOffScreen(GiantTntBlockEntity bomb) {
        return showPreview(bomb);
    }

    @Override
    public boolean shouldRender(GiantTntBlockEntity bomb, Vec3 camera) {
        return showPreview(bomb) || BlockEntityRenderer.super.shouldRender(bomb, camera);
    }

    @Override
    public AABB getRenderBoundingBox(GiantTntBlockEntity bomb) {
        return showPreview(bomb) ? AABB.of(previewBounds(bomb)) : GiantTnt.modelBounds(bomb.getBlockPos());
    }

    public static void highlight(RenderHighlightEvent.Block event) {
        var level = Minecraft.getInstance().level;
        var pos = event.getTarget().getBlockPos();
        var state = level.getBlockState(pos);
        if (state.getBlock() instanceof GiantTntPartBlock) {
            pos = GiantTntPartBlock.center(state, pos);
        } else if (state.getBlock().asItem() != GiantTnt.ITEM.get()) {
            return;
        }
        var camera = event.getCamera().getPosition();
        var box = GiantTnt.modelBounds(pos).move(-camera.x, -camera.y, -camera.z);
        LevelRenderer.renderLineBox(event.getPoseStack(), event.getMultiBufferSource().getBuffer(RenderType.lines()),
                box, 0, 0, 0, 0.4f);
        event.setCanceled(true);
    }
}
