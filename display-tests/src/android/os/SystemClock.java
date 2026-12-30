package android.os;

public final class SystemClock {
    private static long now;
    public static long elapsedRealtime() { return now; }
    public static void sleep(long ms) { now += ms; }
}
