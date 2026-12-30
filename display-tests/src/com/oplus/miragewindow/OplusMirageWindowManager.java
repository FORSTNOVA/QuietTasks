package com.oplus.miragewindow;

import android.os.Bundle;
import android.os.SystemClock;
import host.Device.Display;
import host.Device.Task;
import static host.Device.device;

public final class OplusMirageWindowManager {
    public static OplusMirageWindowManager getInstance() { return new OplusMirageWindowManager(); }

    public int getMirageDisplayCastMode(int id) {
        Display screen = device.screens.get(id);
        if (screen != null) return screen.castMode;
        Long deadline = device.retiring.get(id);
        return deadline != null && SystemClock.elapsedRealtime() < deadline ? 7 : -1;
    }

    public int createVirtualDisplayDevice(Bundle options) {
        device.options = options;
        int used = 0;
        for (int id : device.screens.keySet()) if (getMirageDisplayCastMode(id) == 7) used++;
        for (int id : device.retiring.keySet()) if (getMirageDisplayCastMode(id) == 7) used++;
        if (device.refuseCreation || used >= 3) {
            device.calls.add("create -1");
            return -1;
        }
        int id = device.nextId++;
        device.calls.add("create " + id);
        device.screens.put(id, new Display(id, device.publicationDelay, device.windowDelay));
        return id;
    }

    public void moveTaskToDisplay(int id, int display, boolean onTop) {
        device.calls.add("move " + id + " " + display + " " + onTop);
        Task task = device.task(id);
        if (task.baseActivity == null) throw new AssertionError("Moved dead task");
        // The vendor API returns normally even when the new display cannot yet accept tasks.
        if (device.ignoreMove || SystemClock.elapsedRealtime() < device.screens.get(display).ready) return;
        task.displayId = display;
        if (onTop && device.takeFocus) device.front(task);
        if (display != 0) device.onPark.run();
    }

    public void releaseVirtualDisplayDevice(int id) {
        device.calls.add("release " + id);
        for (Task task : device.tasks) {
            if (task.displayId == id && task.baseActivity != null) throw new AssertionError("Occupied " + id);
        }
        if (!device.ignoreRelease) device.removeDisplay(id);
    }
}
