package dev.forstnova.quiet;

import android.os.Build;
import android.os.Process;
import android.os.SystemProperties;
import android.util.Log;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.lang.reflect.Method;

/** Legacy Xposed entry point. No app-process hooks, Activity hooks or IPC service. */
public final class WakeHook implements IXposedHookLoadPackage {
    private static final String TAG = "QuietWake";
    private static final String READY = "sys.quiettasks.ready";
    private static final String MODE = "sys.quiettasks.wake";

    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam pkg) throws Throwable {
        if (!"android".equals(pkg.packageName) || Process.myUid() != 1000 || !pkg.isFirstApplication)
            return;
        if (!"PKX110".equals(Build.MODEL) || Build.VERSION.SDK_INT != 37
                || !"PKX110_17.0.0.104(CN01)".equals(SystemProperties.get("ro.build.display.id")))
            throw new IllegalStateException("QuietWake: unsupported firmware " + Build.DISPLAY);

        String session = "051-" + Process.myPid();
        SystemProperties.set(READY, "loading-" + session);
        WakeFramework framework = new WakeFramework(pkg.classLoader);
        Gate gate = new Gate(framework, session);
        for (Method entry : new Method[]{framework.service, framework.provider, framework.broadcast}) {
            if (XposedBridge.hookMethod(entry, gate) == null)
                throw new IllegalStateException("QuietWake: cannot register " + entry);
        }
        // Inactive until all three hooks are installed and the controller enables this session.
        SystemProperties.set(MODE, "off");
        gate.ready = true;
        SystemProperties.set(READY, session);
        Log.i(TAG, "READY " + session + " service provider broadcast, mode=off");
    }

    private static final class Gate extends XC_MethodHook {
        private final WakeFramework framework;
        private final String audit, on;
        private volatile boolean ready;

        Gate(WakeFramework framework, String session) {
            this.framework = framework;
            audit = "audit-" + session;
            on = "on-" + session;
        }

        @Override protected void afterHookedMethod(MethodHookParam param) throws Throwable {
            // Keep ROM exceptions and denials intact. The three methods return true for "prevent".
            if (!ready || param.hasThrowable() || (boolean) param.getResult()) return;
            String mode = SystemProperties.get(MODE);
            if (!on.equals(mode) && !audit.equals(mode)) return;
            String route;
            try {
                route = framework.blockedRoute(param.thisObject, (Method) param.method, param.args);
            } catch (ReflectiveOperationException | RuntimeException failure) {
                ready = false;
                Log.e(TAG, "FAILED " + param.method, failure);
                SystemProperties.set(READY, "failed-" + Process.myPid());
                throw failure;
            }
            if (route != null) {
                boolean block = on.equals(mode);
                Log.i(TAG, (block ? "BLOCK " : "AUDIT ") + route);
                if (block) param.setResult(true);
            }
        }
    }
}
