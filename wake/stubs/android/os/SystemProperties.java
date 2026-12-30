package android.os;

/** Compile-only platform signatures. Never packaged in the APK. */
public final class SystemProperties {
    public static native String get(String key);
    public static native void set(String key, String value);
}
