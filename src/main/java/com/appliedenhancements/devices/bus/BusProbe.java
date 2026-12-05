package com.appliedenhancements.devices.bus;

import appeng.api.config.RedstoneMode;
import appeng.api.networking.IGridNode;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.networking.ticking.TickingRequest;
import appeng.parts.automation.IOBusPart;
import com.appliedenhancements.devices.TransferSettings;
import com.appliedenhancements.devices.TransferTicker;

final class BusProbe implements TransferTicker {
    private final IOBusPart bus;
    private final boolean input;
    TransferSettings settings = TransferSettings.DEFAULT;
    boolean working;
    private long due;
    private long lastMove = Long.MIN_VALUE;
    private int next;

    BusProbe(IOBusPart bus, boolean input) {
        this.bus = bus;
        this.input = input;
    }

    private int interval() {
        if (input) return working ? settings.inputWork() : settings.inputProbe();
        return working ? settings.outputWork() : settings.outputProbe();
    }

    void changed(TransferSettings value) {
        var previous = settings;
        settings = value;
        bus.getHost().markForSave();
        if (previous.inputProbe() == value.inputProbe() && previous.inputWork() == value.inputWork()
                && previous.outputProbe() == value.outputProbe() && previous.outputWork() == value.outputWork()) return;
        working = false;
        due = 0;
        next = 0;
        bus.getMainNode().ifPresent((grid, node) -> grid.getTickManager().alertDevice(node));
    }

    @Override
    public int nextInterval() { return next > 0 ? next : interval(); }

    @Override
    public TickingRequest getTickingRequest(IGridNode node) {
        return new TickingRequest(1, Integer.MAX_VALUE, bus.getTickingRequest(node).isSleeping(), true, interval());
    }

    boolean canDeliverCrafted(long now) {
        return lastMove == Long.MIN_VALUE || now - lastMove >= settings.outputWork();
    }

    void delivered(long now) {
        lastMove = now;
        working = true;
        due = now + interval();
    }

    @Override
    public TickRateModulation tickingRequest(IGridNode node, int elapsed) {
        long now = node.getLevel().getGameTime();
        if (now < due && bus.getRSMode() != RedstoneMode.SIGNAL_PULSE) {
            next = (int) (due - now);
            return TickRateModulation.SAME;
        }
        // AE2 consumes the pending redstone pulse and performs its native availability checks.
        var result = bus.tickingRequest(node, elapsed);
        working = result == TickRateModulation.FASTER || lastMove == now;
        if (working) lastMove = now;
        next = interval();
        due = now + next;
        return result == TickRateModulation.SLEEP ? result : TickRateModulation.SAME;
    }
}
