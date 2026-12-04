package com.appliedenhancements.devices.client;

import java.util.function.Consumer;
import java.util.function.IntSupplier;

import appeng.api.orientation.BlockOrientation;
import appeng.client.gui.Icon;
import com.appliedenhancements.devices.TransferSettings.FaceEdit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.model.data.ModelData;

import static com.appliedenhancements.devices.client.TransferButtons.label;

public final class InterfaceFaceButton extends Button {
    private static final int BUTTON_WIDTH = 18;
    private static final int BUTTON_HEIGHT = 20;
    private static final int GAP = 2;
    public static final int GRID_WIDTH = 3 * BUTTON_WIDTH + 2 * GAP;
    static final int GRID_HEIGHT = 3 * BUTTON_HEIGHT + 2 * GAP;

    // The unrotated machine faces north. Left and right are as seen looking at its front.
    private enum Face {
        TOP("up", Direction.UP, 1, 0), LEFT("left", Direction.EAST, 0, 1),
        FRONT("front", Direction.NORTH, 1, 1), RIGHT("right", Direction.WEST, 2, 1),
        BOTTOM("down", Direction.DOWN, 1, 2), BACK("back", Direction.SOUTH, 2, 2);

        final String label;
        final Direction local;
        final int column, row;

        Face(String label, Direction local, int column, int row) {
            this.label = label;
            this.local = local;
            this.column = column;
            this.row = row;
        }
    }

    private final Face face;
    private final BlockEntity host;
    private final IntSupplier faces;
    private final boolean input;
    private BlockState neighbor;
    private Direction worldSide;
    private ItemStack icon = ItemStack.EMPTY;
    private boolean selected;

    public static void addGrid(int x, int y, BlockEntity host, boolean input, IntSupplier faces,
            Consumer<FaceEdit> edit, Consumer<InterfaceFaceButton> add) {
        for (var face : Face.values()) add.accept(new InterfaceFaceButton(x, y, face, host, input, faces, edit));
    }

    private InterfaceFaceButton(int x, int y, Face face, BlockEntity host, boolean input, IntSupplier faces,
            Consumer<FaceEdit> edit) {
        super(x + face.column * (BUTTON_WIDTH + GAP), y + face.row * (BUTTON_HEIGHT + GAP),
                BUTTON_WIDTH, BUTTON_HEIGHT, Component.empty(), button -> edit.accept(
                        new FaceEdit(face.local.ordinal(), (faces.getAsInt() & (1 << face.local.ordinal())) == 0)),
                DEFAULT_NARRATION);
        this.face = face;
        this.host = host;
        this.faces = faces;
        this.input = input;
        refresh();
    }

    private void refresh() {
        var level = host.getLevel();
        var player = Minecraft.getInstance().player;
        int mask = faces.getAsInt();
        active = level != null && player != null && mask >= 0;
        if (!active) return;
        var side = BlockOrientation.get(host).rotate(face.local);
        var pos = host.getBlockPos().relative(side);
        var state = level.getBlockState(pos);
        boolean enabled = (mask & (1 << face.local.ordinal())) != 0;
        if (state == neighbor && worldSide == side && enabled == selected) return;
        if (state != neighbor || worldSide != side) {
            icon = ItemStack.EMPTY;
            if (!state.isAir()) {
                var hit = new BlockHitResult(Vec3.atCenterOf(pos).relative(side.getOpposite(), 0.5), side.getOpposite(), pos, false);
                icon = state.getCloneItemStack(hit, level, pos, player);
                if (icon.isEmpty() && !state.getFluidState().isEmpty()) {
                    icon = new ItemStack(state.getFluidState().getType().getBucket());
                }
            }
        }
        neighbor = state;
        worldSide = side;
        selected = enabled;
        var name = label("face_mode", label(face.label), label(side.getName()),
                label(enabled ? (input ? "extract" : "eject") : "disabled"));
        setMessage(name);
        setTooltip(Tooltip.create(name.copy().append("\n").append(state.getBlock().getName())));
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        refresh();
        var background = active && selected ? Icon.TOOLBAR_BUTTON_BACKGROUND_FOCUS : Icon.TOOLBAR_BUTTON_BACKGROUND;
        background.getBlitter().dest(getX(), getY()).blit(graphics);
        if (active && isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard()) {
            graphics.renderOutline(getX() - 1, getY() - 1, width + 2, height + 2, 0xffffffff);
        }
        int iconX = getX() + (width - 16) / 2;
        int iconY = getY() + 1;
        if (!icon.isEmpty()) {
            graphics.renderFakeItem(icon, iconX, iconY);
        } else if (neighbor != null && !neighbor.isAir()) {
            var model = Minecraft.getInstance().getBlockRenderer().getBlockModel(neighbor);
            graphics.blit(iconX, iconY, 0, 16, 16, model.getParticleIcon(ModelData.EMPTY));
        }
    }
}
