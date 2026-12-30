package de.robv.android.xposed;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

public final class XposedBridge {
    public static final Map<String,Method> methods = new LinkedHashMap<>();
    public static boolean rejectBroadcast;
    private static XC_MethodHook hook;
    public static Object hookMethod(Method m, XC_MethodHook h) {
        if (rejectBroadcast && m.getName().equals("shouldPreventSendReceiver")) return null;
        methods.put(m.getName(), m);
        hook=h;
        return h;
    }
    public static boolean invoke(String name, Object manager, boolean result, boolean error,
                                 Object... args) throws Throwable {
        XC_MethodHook.MethodHookParam p=new XC_MethodHook.MethodHookParam();
        p.thisObject=manager;
        Method registered=methods.get(name);
        // ART may supply a different reflection object for the same method.
        p.method=manager.getClass().getDeclaredMethod(name,registered.getParameterTypes());
        p.args=args;
        p.result=result;
        p.error=error;
        hook.afterHookedMethod(p);
        return (boolean) p.result;
    }
}
