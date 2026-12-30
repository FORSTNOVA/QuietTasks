package android.media.session;

import android.content.ComponentName;
import android.os.IBinder;
import android.os.ServiceManager;
import java.util.ArrayList;
import java.util.List;

public final class ISessionManager {
    public static final List<MediaSession.Token> active = new ArrayList<>();

    public static final class Stub {
        public static ISessionManager asInterface(IBinder binder) {
            if(binder!=ServiceManager.media) throw new AssertionError("wrong session service");
            return new ISessionManager();
        }
    }

    public List<MediaSession.Token> getSessions(ComponentName listener,int user,String owner) {
        if(listener!=null || user!=0 || owner!=null) throw new AssertionError("wrong media filter");
        return new ArrayList<>(active);
    }
}
