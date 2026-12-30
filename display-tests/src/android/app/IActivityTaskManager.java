package android.app;

import host.Device.Task;
import static host.Device.device;

public final class IActivityTaskManager {
    public void setFocusedTask(int id) {
        Task t = device.task(id);
        if (t.displayId != 0 || t.baseActivity == null) throw new AssertionError("Invalid focus " + id);
        device.calls.add("focus " + id);
        device.front(t);
    }
}
