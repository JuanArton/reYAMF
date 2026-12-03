package com.mja.reyamf.xposed;

import com.mja.reyamf.xposed.IOpenCountListener;
import com.mja.reyamf.xposed.IAppLaunchListener;
import com.mja.reyamf.common.model.AppInfo;
import com.mja.reyamf.xposed.IAppListCallback;
import com.mja.reyamf.xposed.IAppIconCallback;
import com.mja.reyamf.xposed.IWindowClient;
import android.view.Surface;
import android.view.MotionEvent;

interface IYAMFManager {
    String getVersionName();

    int getVersionCode();

    int getUid();

    void createWindow();

    long getBuildTime();

    String getConfigJson();

    void updateConfig(String newConfig);

    void registerOpenCountListener(IOpenCountListener iOpenCountListener);

    void unregisterOpenCountListener(IOpenCountListener iOpenCountListener);

    void currentToWindow();

    void resetAllWindow();

    List<AppInfo> getAppList();

    void createWindowUserspace(in AppInfo appInfo);

    void getAppListAsync(IAppListCallback callback);

    void getAppIcon(IAppIconCallback callback, in AppInfo appInfo);

    void collapseStatusBarPanel();

    void registerWindowClient(IWindowClient client);

    void unregisterWindowClient(IWindowClient client);

    void setWindowSurface(int displayId, in @nullable Surface surface);

    void resizeVirtualDisplay(int displayId, int width, int height, int dpi);

    void injectMotionEvent(int displayId, in MotionEvent event);

    void moveToFullscreen(int displayId);

    void destroyWindow(int displayId);

    void windowMovedToTop(int displayId);

    void registerAppLaunchListener(IAppLaunchListener listener);

    void unregisterAppLaunchListener(IAppLaunchListener listener);
}
