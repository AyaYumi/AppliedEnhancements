package com.appliedenhancements.devices;

import appeng.api.networking.ticking.IGridTickable;

/** Supplies the next deadline to AE2's existing grid tick queue. */
public interface TransferTicker extends IGridTickable {
    int nextInterval();
}
