package dev.forstnova.quiet;

import android.content.pm.ApplicationInfo;
import android.os.IBinder;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** PKX110. The vendor game list also covers games with no Android game category. */
final class Games {
    private static final Pattern PACKAGE=Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:[.][A-Za-z][A-Za-z0-9_]*)*");
    private static final long REFRESH_MS=30_000;
    private long next;
    private Set<String> catalog;
    private String failure;

    static Set<String> read() throws ReflectiveOperationException,IOException {
        Object binder=Class.forName("android.os.ServiceManager")
                .getMethod("getService",String.class).invoke(null,"oplusoiface");
        if(binder==null) throw new IOException("oplusoiface unavailable");
        Object service=Class.forName("com.oplus.oiface.IOIfaceInternalService$Stub")
                .getMethod("asInterface",IBinder.class).invoke(null,binder);
        String[] names=(String[])Class.forName("com.oplus.oiface.IOIfaceInternalService")
                .getMethod("getInstalledGameList").invoke(service);
        if(names==null) throw new IOException("oplusoiface returned null game list");
        Set<String> result=new HashSet<>();
        for(String name:names) {
            if(name==null || !PACKAGE.matcher(name).matches())
                throw new IOException("Invalid game package from oiface: "+name);
            result.add(name);
        }
        return result;
    }

    void refresh(long now) {
        if(now<next) return;
        next=now+REFRESH_MS;
        try {
            catalog=read();
            if(failure!=null) Quiet.log("GAMES_RECOVERED");
            failure=null;
        } catch(ReflectiveOperationException | IOException error) {
            catalog=null;
            failure=error.toString();
            Quiet.log("GAMES_FAILED "+failure);
            error.printStackTrace(System.out);
        }
    }

    // Only an already verified single-owner, third-party UID can use this decision.
    @SuppressWarnings("deprecation")
    boolean allows(String pkg,ApplicationInfo app) {
        if(failure!=null) return false;
        if(app.category!=ApplicationInfo.CATEGORY_UNDEFINED)
            return app.category==ApplicationInfo.CATEGORY_GAME;
        return (app.flags & ApplicationInfo.FLAG_IS_GAME)!=0 || catalog.contains(pkg);
    }

    String status() {
        return failure==null ? "" : "游戏识别失败，已暂停虚拟屏 "+failure+"\n";
    }
}
