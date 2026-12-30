package android.app;

import host.Device.Task;
import java.util.ArrayList;
import java.util.List;
import static host.Device.device;

public final class ActivityTaskManager {
    public static ActivityTaskManager getInstance() { return new ActivityTaskManager(); }
    public static IActivityTaskManager getService() { return new IActivityTaskManager(); }
    public List<Task> getTasks(int max) {
        return new ArrayList<>(device.tasks.subList(0, Math.min(max, device.tasks.size())));
    }
}
