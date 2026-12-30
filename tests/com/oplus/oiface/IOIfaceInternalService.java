package com.oplus.oiface;

import android.os.IBinder;
import android.os.ServiceManager;

public final class IOIfaceInternalService {
    public static String[] catalog=new String[0];
    public static int calls;
    public static final class Stub {
        public static IOIfaceInternalService asInterface(IBinder binder) {
            if(binder!=ServiceManager.oiface) throw new AssertionError("wrong game service");
            return new IOIfaceInternalService();
        }
    }
    public String[] getInstalledGameList() {
        calls++;
        return catalog;
    }
}
