package android.os;

import android.view.IWindowManager;
import com.oplus.vrr.IOPlusRefreshRate;

public final class ServiceManager {
    public static IBinder getService(String name) {
        switch (name) {
            case "window": return new IWindowManager();
            case "oplus_vrr_service": return new IOPlusRefreshRate();
            default: throw new AssertionError("Unexpected service " + name);
        }
    }
}
