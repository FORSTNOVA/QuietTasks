package android.view;

import android.graphics.Point;
import android.os.IBinder;
import android.os.SystemClock;
import host.Device.Display;
import static host.Device.device;

public final class IWindowManager implements IBinder {
    public static final class Stub {
        public static IWindowManager asInterface(IBinder binder) { return (IWindowManager) binder; }
    }

    public void getBaseDisplaySize(int id, Point point) {
        Display d = device.screens.get(id);
        if (SystemClock.elapsedRealtime() < d.published) throw new AssertionError("Unpublished ID");
        point.x = d.logicalWidth;
        point.y = SystemClock.elapsedRealtime() >= d.ready ? d.logicalHeight : 0;
        if (point.y > 0) device.onReady.run();
    }
}
