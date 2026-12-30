package android.content;
public final class ComponentName {
    private final String pkg, className;
    public ComponentName(String pkg) { this(pkg,pkg+".Activity"); }
    public ComponentName(String pkg,String className) { this.pkg = pkg; this.className=className; }
    public String getPackageName() { return pkg; }
    public String getClassName() { return className; }
}
