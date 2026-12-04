package com.appliedenhancements.devices;

public interface TransferHost {
    TransferSettings.Kind transferKind();
    TransferSettings transferSettings();
    void setTransferSettings(TransferSettings settings);
    /** Bit 0 is active input, bit 1 is active output. */
    int activeTransfers();
}
