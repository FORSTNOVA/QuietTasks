package android.util;

public final class Log {
    public static String last;
    public static int i(String tag, String text) { last = tag + " " + text; return 0; }
    public static int e(String tag, String text, Throwable error) { return i(tag, text + error); }
}
