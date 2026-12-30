package android.os;

// Each sleep in the real worker loop advances a single deterministic test step.
public final class SystemClock {
    public interface Step { void run() throws Exception; }
    public static Step next;
    private static long now = 100000;
    public static long elapsedRealtime() { return now; }
    public static void sleep(long ms) throws Exception {
        now += 400;
        next.run();
    }
}
