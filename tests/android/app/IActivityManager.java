package android.app;

import android.app.ActivityManager.RecentTaskInfo;
import android.app.ActivityManager.RunningAppProcessInfo;
import android.app.ActivityManager.RunningTaskInfo;
import android.os.IBinder;
import java.util.*;

public final class IActivityManager {
    public final List<RecentTaskInfo> recent = new ArrayList<>();
    public final List<RunningAppProcessInfo> running = new ArrayList<>();
    public final List<ActivityManager.RunningServiceInfo> services = new ArrayList<>();
    public List<ActivityManager.RunningServiceInfo> getServices(int limit,int flags) { return services; }
    public final RunningTaskInfo top = new RunningTaskInfo();
    public final List<RunningTaskInfo> stack = new ArrayList<>(Collections.singletonList(top));
    public final List<String> stopped = new ArrayList<>();
    public final Map<Integer, IBinder> holds = new HashMap<>();
    public final List<Integer> releases = new ArrayList<>();
    public ITaskStackListener listener;

    public final class TaskList {
        public List<RecentTaskInfo> getList() { return recent; }
    }
    public TaskList getRecentTasks(int limit, int flags, int user) {
        if (user != 0) throw new AssertionError("unexpected recents user " + user);
        // Avoid waiting for real polling time even when the snapshot contains no apps.
        listener.onTaskStackChanged();
        return new TaskList();
    }
    public List<RunningTaskInfo> getTasks(int limit) {
        return stack.subList(0, Math.min(limit, stack.size()));
    }
    public void registerTaskStackListener(ITaskStackListener l) { listener = l; }
    public List<RunningAppProcessInfo> getRunningAppProcesses() {
        return running;
    }
    public void setProcessImportant(IBinder token, int pid, boolean important, String reason) {
        if (important) {
            if (holds.put(pid, token) != null) throw new AssertionError("duplicate hold " + pid);
        } else {
            releases.add(pid);
            if (holds.remove(pid) != token)
                throw new AssertionError("released a different token for " + pid);
        }
    }
    public void forceStopPackage(String pkg, int user) {
        if (user != 0) throw new AssertionError("unexpected user " + user);
        stopped.add(pkg);
    }
}
