package com.mja.reyamf.xposed;

import android.os.Bundle;

interface IWindowClient {
    void onWindowCreated(int displayId, in Bundle windowConfig);

    void onTaskUpdated(int displayId, in Bundle taskData);

    void onTaskRemoved(int displayId);

    void onRotationChanged(int displayId, int rotation);

    void onTopDisplayChanged(int topDisplayId);

    void onFocusedDisplayChanged(int focusedDisplayId);

    void onResetAllWindow();
}
