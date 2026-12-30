package android.content;
public final class ComponentName {
    private final String pkg;
    public ComponentName(String pkg) { this.pkg = pkg; }
    public String getPackageName() { return pkg; }
}
