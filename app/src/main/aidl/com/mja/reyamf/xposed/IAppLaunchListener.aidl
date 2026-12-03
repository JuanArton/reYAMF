package com.mja.reyamf.xposed;

oneway interface IAppLaunchListener {
    void onAppLaunched(String packageName, int userId);
}
