package android.app;
import android.content.ComponentName;
public class TaskInfo {
    public ComponentName realActivity, baseActivity, topActivity;
    public boolean isVisible, isSleeping, isFocused;
    public int userId, displayId, effectiveUid;
}
