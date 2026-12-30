package com.oplus.vrr;

import android.os.IBinder;
import static host.Device.device;

public final class IOPlusRefreshRate implements IBinder {
    public static final class Stub {
        public static IOPlusRefreshRate asInterface(IBinder binder) { return (IOPlusRefreshRate) binder; }
    }
    public boolean setFrameRateTargetControl(float fps, String pkg, boolean reset, String tag) {
        if (!("QuietTasks:" + pkg).equals(tag) || fps != (reset ? 0f : 5f))
            throw new AssertionError("Wrong VRR request " + tag + " " + fps);
        device.calls.add((reset ? "reset " : "cap ") + pkg);
        if (pkg.equals(reset ? device.denyReset : device.denyCap)) return false;
        if (reset) device.capped.remove(pkg);
        else device.capped.add(pkg);
        return true;
    }
}
