package android.content.pm;

import java.util.HashMap;
import java.util.Map;

public final class IPackageManager {
    public final Map<String, ApplicationInfo> apps = new HashMap<>();
    public ApplicationInfo getApplicationInfo(String name, long flags, int user) {
        if (user != 0) throw new AssertionError("unexpected user " + user);
        return apps.get(name);
    }
    public String[] getPackagesForUid(int uid) {
        return apps.keySet().stream().filter(k -> apps.get(k).uid == uid).toArray(String[]::new);
    }
}
