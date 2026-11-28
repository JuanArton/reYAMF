package android.app;

import android.os.IBinder;
import android.os.RemoteException;

public abstract class TaskStackListener extends ITaskStackListener.Stub {
    public TaskStackListener() {}

    @Override
    public IBinder asBinder() {
        throw new UnsupportedOperationException();
    }

    @Override
    public void onTaskMovedToFront(ActivityManager.RunningTaskInfo taskInfo) throws RemoteException {}

    @Override
    public void onTaskDescriptionChanged(ActivityManager.RunningTaskInfo taskInfo) throws RemoteException {}

    @Override
    public void onTaskRemovalStarted(ActivityManager.RunningTaskInfo taskInfo) throws RemoteException {}

    @Override
    public void onTaskRemoved(int taskId) throws RemoteException {}
}
