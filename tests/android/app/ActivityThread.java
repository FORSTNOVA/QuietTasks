package android.app;
import android.content.pm.IPackageManager;
public final class ActivityThread {
    private static final IPackageManager PM = new IPackageManager();
    public static IPackageManager getPackageManager() { return PM; }
}
