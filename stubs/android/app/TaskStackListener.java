package android.app;
// Compile-only. BootClassLoader supplies the ROM's ITaskStackListener.Stub.
public abstract class TaskStackListener {
    public void onTaskStackChanged() {}
    public void onTaskRemovalStarted(ActivityManager.RunningTaskInfo info) {}
    public void onTaskRemoved(int id) {}
}
