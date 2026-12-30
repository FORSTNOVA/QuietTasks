package android.app;
import android.content.ComponentName;

public final class ActivityManager {
    private static final IActivityManager AM = new IActivityManager();
    public static IActivityManager getService() { return AM; }
    public static final class RunningAppProcessInfo {
        public static final int IMPORTANCE_SERVICE=300, IMPORTANCE_CACHED=400;
        public boolean isFocused;
        public int flags,processState=19;
        public int importance=IMPORTANCE_CACHED;
        public int pid, uid;
        public String processName;
        public RunningAppProcessInfo(int pid, int uid) {
            this.pid = pid;
            this.uid = uid;
            processName = "org.test.process";
        }
    }
    public static final class RecentTaskInfo extends TaskInfo {
        public int persistentId;
        public RecentTaskInfo(int id, String pkg, boolean visible) {
            persistentId = id;
            effectiveUid = ActivityThread.getPackageManager().apps.get(pkg).uid;
            realActivity = new ComponentName(pkg);
            baseActivity = realActivity;
            isVisible = visible;
        }
    }
    public static final class RunningTaskInfo extends TaskInfo {}
    public static final class RunningServiceInfo {
        public int uid;
        public boolean foreground;
    }
}
