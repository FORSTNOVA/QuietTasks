package de.robv.android.xposed;

import java.lang.reflect.Member;

public abstract class XC_MethodHook {
    public static final class MethodHookParam {
        public Object thisObject;
        public Object[] args;
        public Member method;
        public boolean error;
        public Object result;
        public boolean hasThrowable() { return error; }
        public Object getResult() { return result; }
        public void setResult(Object value) { result = value; }
    }
    protected abstract void afterHookedMethod(MethodHookParam p) throws Throwable;
}
