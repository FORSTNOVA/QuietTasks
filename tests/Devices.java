package dev.forstnova.quiet;

import android.app.ActivityManager;
import android.app.ActivityManager.RecentTaskInfo;
import java.io.File;
import java.util.*;

final class KeepDisplay {
    static final Map<Integer, String> parked = new HashMap<>();
    static final List<Integer> focused = new ArrayList<>();
    static final List<Integer> attempts = new ArrayList<>();
    static Runnable afterTransfer;
    static final class Cancelled extends Exception {
        Cancelled(String message) { super(message); }
    }
    static final class ParkRejected extends Exception {
        ParkRejected(String message) { super(message); }
    }
    static final Set<Integer> reject = new HashSet<>();
    static final Set<Integer> cancel = new HashSet<>();
    KeepDisplay(File dir) {}

    boolean deferPark(int id, String pkg) { return false; }
    void retryReleases() {}
    boolean hasCapacity() { return parked.size() < 3; }

    int park(int id, String pkg) throws Cancelled, ParkRejected {
        if (!hasCapacity()) throw new AssertionError("more than three displays");
        attempts.add(id);
        if (reject.remove(id)) throw new ParkRejected("test rejection " + id);
        if (cancel.remove(id)) throw new Cancelled("test cancellation " + id);
        RecentTaskInfo task = ActivityManager.getService().recent.stream()
                .filter(t -> t.persistentId == id).findFirst().get();
        if (task.displayId != 0 || task.baseActivity == null || task.isVisible || task.isFocused
                || !pkg.equals(task.realActivity.getPackageName()))
            throw new AssertionError("cannot park task " + id);
        if (parked.put(id, pkg) != null) throw new AssertionError("duplicate park " + id);
        task.displayId = id + 10;
        if (afterTransfer != null) afterTransfer.run();
        return task.displayId;
    }
    void restore(int id, String pkg, boolean focus) {
        if (!pkg.equals(parked.remove(id))) throw new AssertionError("wrong lease " + id);
        for (RecentTaskInfo task : ActivityManager.getService().recent) {
            if (task.persistentId == id) {
                task.displayId = 0;
                if (focus) {
                    task.isVisible = true;
                    focused.add(id);
                }
            }
        }
    }
}
