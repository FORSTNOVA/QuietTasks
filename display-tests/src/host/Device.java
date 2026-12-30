package host;

import android.content.ComponentName;
import android.os.Bundle;
import android.os.SystemClock;
import java.util.*;

/** One simulated system_server survives successive KeepDisplay instances. */
public final class Device {
    public static Device device;
    public final List<Task> tasks = new ArrayList<>();
    public final Map<Integer, Display> screens = new HashMap<>();
    public final Map<Integer, Long> retiring = new HashMap<>();
    public final List<String> calls = new ArrayList<>();
    public final Set<String> capped = new HashSet<>();
    public String denyCap, denyReset;
    public int publicationDelay, windowDelay, retirementDelay, nextId = 10;
    public boolean takeFocus = true, ignoreMove, ignoreRelease, refuseCreation;
    public Runnable onReady = () -> {};
    public Runnable onPark = () -> {};
    public Bundle options;

    public Device() {
        screens.put(0, new Display(0, 0, 0));
    }

    // DisplayManager drops the ID before the vendor service frees the APP_KEEP slot.
    public void removeDisplay(int id) {
        Display old = screens.remove(id);
        if (old == null) throw new AssertionError("Unknown display " + id);
        if (old.castMode == 7 && retirementDelay > 0)
            retiring.put(id, SystemClock.elapsedRealtime() + retirementDelay);
    }

    public static final class Display {
        public int logicalWidth = 1080, logicalHeight = 2400, logicalDensityDpi = 420;
        public float physicalXDpi = 441.5f, physicalYDpi = 437.25f;
        public final int type;
        public int castMode;
        public String uniqueId, name;
        public final long published, ready;
        public Display(int id, int publicationDelay, int windowDelay) {
            type = id == 0 ? 1 : 5;
            castMode = id == 0 ? -1 : 7;
            uniqueId = id == 0 ? "local:0" : "oplus_mirage_keep_alive:" + id;
            name = id == 0 ? "primary" : "Mirage_keepalive_display";
            published = SystemClock.elapsedRealtime() + publicationDelay;
            ready = published + windowDelay;
        }
    }

    public static final class Task {
        public final int taskId;
        public int displayId, userId;
        public ComponentName baseActivity, realActivity;
        public boolean isVisible = true, isFocused, isSleeping;
        Task(int id, String pkg) {
            taskId = id;
            baseActivity = realActivity = new ComponentName(pkg);
        }
    }

    public Task add(int id, String pkg) {
        Task task = new Task(id, pkg);
        tasks.add(task);
        return task;
    }

    public Task task(int id) {
        for (Task t : tasks) if (t.taskId == id) return t;
        throw new AssertionError("Accessed missing task " + id);
    }

    public void front(Task task) {
        tasks.remove(task);
        tasks.add(0, task);
    }
}
