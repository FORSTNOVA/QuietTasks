package android.os;

public final class SystemProperties {
    public static String get(String key) { return System.getProperty(key, ""); }
    public static void set(String key, String value) { System.setProperty(key, value); }
}
