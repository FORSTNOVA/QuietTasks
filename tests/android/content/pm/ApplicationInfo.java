package android.content.pm;
public final class ApplicationInfo {
    public static final int FLAG_SYSTEM = 1, FLAG_UPDATED_SYSTEM_APP = 128, FLAG_IS_GAME = 1<<25;
    public static final int CATEGORY_UNDEFINED = -1;
    public static final int CATEGORY_GAME = 0, CATEGORY_AUDIO = 1, CATEGORY_VIDEO = 2, CATEGORY_SOCIAL = 4;
    public int category = -1;
    public int uid, flags;
    public String sourceDir="/data/app/test/base.apk";
    public ApplicationInfo(int uid, int flags) { this.uid = uid; this.flags = flags; }
}
