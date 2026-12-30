package android.content;

public final class Intent {
    public static final int FLAG_GRANT_READ_URI_PERMISSION = 1, FLAG_GRANT_WRITE_URI_PERMISSION = 2,
            FLAG_RECEIVER_FOREGROUND = 0x10000000;
    public String action, data, clip;
    public int flags;
    public int getFlags() { return flags; }
    public String getAction() { return action; }
    public String getData() { return data; }
    public String getClipData() { return clip; }
}
