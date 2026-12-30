package android.hardware.display;

import android.os.SystemClock;
import host.Device.Display;
import static host.Device.device;

public final class DisplayManagerGlobal {
    public static DisplayManagerGlobal getInstance() { return new DisplayManagerGlobal(); }
    public int[] getDisplayIds(boolean includeDisabled) {
        return device.screens.keySet().stream().mapToInt(Integer::intValue).toArray();
    }
    public Display getDisplayInfo(int id) {
        Display d = device.screens.get(id);
        return d != null && SystemClock.elapsedRealtime() >= d.published ? d : null;
    }
}
