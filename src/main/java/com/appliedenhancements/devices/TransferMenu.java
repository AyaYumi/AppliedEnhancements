package com.appliedenhancements.devices;

public interface TransferMenu {
    TransferSettings transferValues();
    TransferSettings.Kind kind();
    int activity();
    void editTransfer(TransferSettings.Edit edit);
}
