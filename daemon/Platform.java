package dev.forstnova.quiet;

import android.app.ActivityManager;
import android.app.TaskStackListener;
import android.content.ComponentName;
import android.content.pm.ApplicationInfo;
import android.os.Binder;
import android.os.IBinder;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.*;

/** The user-0 binder contracts of PKX110, API 37. */
final class Platform {
    private final Class<?> amClass = Class.forName("android.app.IActivityManager");
    private final Object am = ActivityManager.class.getMethod("getService").invoke(null);
    private final Class<?> pmClass = Class.forName("android.content.pm.IPackageManager");
    private final Object pm = Class.forName("android.app.ActivityThread").getMethod("getPackageManager").invoke(null);
    private final Method processes = amClass.getMethod("getRunningAppProcesses");
    private final Method important = amClass.getMethod("setProcessImportant", IBinder.class,int.class,boolean.class,String.class);
    private final Method recent = amClass.getMethod("getRecentTasks",int.class,int.class,int.class);
    private final Method getList = recent.getReturnType().getMethod("getList");
    private final Class<?> task = Class.forName("android.app.TaskInfo");
    private final Field real = task.getField("realActivity");
    private final Field base = task.getField("baseActivity");
    private final Field topActivity = task.getField("topActivity");
    private final Class<?> proc = ActivityManager.RunningAppProcessInfo.class;
    private final Field processFlags = proc.getField("flags");
    private final Field processFocused = proc.getField("isFocused");
    private final Field processState = proc.getField("processState");
    private final Method services = amClass.getMethod("getServices",int.class,int.class);
    private final Field user = task.getField("userId");
    private final Field uid = task.getField("effectiveUid");
    private final Field visible = task.getField("isVisible");
    private final Field sleeping = task.getField("isSleeping");
    private final Field display = task.getField("displayId");
    private final Field focused = task.getField("isFocused");
    private final Method lookup = pmClass.getMethod("getApplicationInfo",String.class,long.class,int.class);
    private final Method owners = pmClass.getMethod("getPackagesForUid",int.class);
    private final Object media = Class.forName("android.media.session.ISessionManager$Stub")
            .getMethod("asInterface", IBinder.class).invoke(null, Class.forName("android.os.ServiceManager")
                    .getMethod("getService",String.class).invoke(null,"media_session"));
    private final Method sessions = Class.forName("android.media.session.ISessionManager")
            .getMethod("getSessions",ComponentName.class,int.class,String.class);
    private final Method sessionUid = Class.forName("android.media.session.MediaSession$Token").getMethod("getUid");

    Platform() throws Exception {
        if(media==null) throw new IllegalStateException("media_session unavailable");
    }

    // The API 37 session manager supplies the owner UID. No controller or media metadata needed.
    Set<Integer> mediaUids() throws ReflectiveOperationException {
        // Last parameter filters by the session owner's package. Include every user-0 owner.
        List<?> active=(List<?>)sessions.invoke(media,null,0,null);
        Set<Integer> uids=new HashSet<>();
        for(Object token:active) uids.add((Integer)sessionUid.invoke(token));
        return uids;
    }

    private static boolean thirdParty(ApplicationInfo app,int expectedUid) {
        // Recents can outlive uninstall and a UID can be reassigned.
        return app != null && app.uid == expectedUid && app.uid >= 10000 && app.uid < 20000
                && (app.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0;
    }

    ApplicationInfo eligibleApp(String name, int expectedUid) throws Exception {
        ApplicationInfo app = (ApplicationInfo) lookup.invoke(pm,name,0L,0);
        if (!thirdParty(app,expectedUid)) return null;
        String[] packages = (String[]) owners.invoke(pm,app.uid);
        return packages != null && packages.length == 1 && name.equals(packages[0]) ? app : null;
    }

    // Resolve by UID, never by truncating a process name at ':'.
    Map<Integer,String> patrolOwners(Set<Integer> uids) throws Exception {
        Map<Integer,String> result=new LinkedHashMap<>();
        for(int id:uids) {
            String[] packages=(String[])owners.invoke(pm,id);
            if(packages==null || packages.length!=1) continue;
            String name=packages[0];
            ApplicationInfo app=(ApplicationInfo)lookup.invoke(pm,name,0L,0);
            if(thirdParty(app,id) && app.sourceDir.startsWith("/data/app/")) result.put(id,name);
        }
        return result;
    }

    // Include windows hosted inside another package's task, on every display.
    void protectWindows(Set<String> packages,Set<Integer> uids) throws Exception {
        List<?> stack=(List<?>)amClass.getMethod("getTasks",int.class).invoke(am,Integer.MAX_VALUE);
        for(Object entry:stack) {
            if(user.getInt(entry)!=0 || !(visible.getBoolean(entry) || focused.getBoolean(entry))) continue;
            uids.add(uid.getInt(entry));
            for(ComponentName cn:new ComponentName[]{((ActivityManager.RunningTaskInfo)entry).topActivity,
                    (ComponentName)real.get(entry),(ComponentName)base.get(entry)})
                if(cn!=null) packages.add(cn.getPackageName());
        }
    }

    @SuppressWarnings("unchecked")
    List<ActivityManager.RunningAppProcessInfo> running() throws Exception {
        return (List<ActivityManager.RunningAppProcessInfo>) processes.invoke(am);
    }

    static final class Tasks {
        final int uid;
        final Set<Integer> ids = new HashSet<>();
        final Set<Integer> onPrimary = new HashSet<>();
        final Set<Integer> live = new HashSet<>();
        boolean showing, sleeping, wechatHome;
        Tasks(int uid) { this.uid=uid; }
    }

    boolean launcherOnTop() throws Exception {
        List<?> tasks = (List<?>)amClass.getMethod("getTasks",int.class).invoke(am,32);
        for (Object entry:tasks) {
            if (display.getInt(entry)!=0) continue;
            ComponentName top=((ActivityManager.RunningTaskInfo)entry).topActivity;
            return top!=null && top.getPackageName().equals("com.android.launcher");
        }
        return false;
    }

    Map<String,Tasks> tasks() throws Exception {
        Map<String,Tasks> result = new LinkedHashMap<>();
        List<?> items=(List<?>)getList.invoke(recent.invoke(am,256,0,0));
        for (Object entry:items) {
            ComponentName cn=(ComponentName)real.get(entry);
            if (cn==null || user.getInt(entry)!=0) continue;
            int owner=uid.getInt(entry);
            String name=cn.getPackageName();
            Tasks t=result.computeIfAbsent(name, key -> new Tasks(owner));
            if (t.uid!=owner) throw new IllegalStateException("同包任务 UID 冲突 "+name);
            int id=((ActivityManager.RecentTaskInfo)entry).persistentId;
            t.ids.add(id);
            if(name.equals(MiniPrograms.WECHAT)) {
                ComponentName top=(ComponentName)topActivity.get(entry);
                t.wechatHome=top!=null && name.equals(top.getPackageName())
                        && "com.tencent.mm.ui.LauncherUI".equals(top.getClassName());
            }
            if(base.get(entry)!=null) t.live.add(id);
            if (display.getInt(entry)==0) {
                t.onPrimary.add(id);
                t.sleeping |= sleeping.getBoolean(entry);
                t.showing |= (visible.getBoolean(entry) || focused.getBoolean(entry)) && !sleeping.getBoolean(entry);
            }
        }
        return result;
    }

    void listen(TaskStackListener listener) throws Exception {
        amClass.getMethod("registerTaskStackListener",Class.forName("android.app.ITaskStackListener")).invoke(am,listener);
    }

    boolean serviceOnly(ActivityManager.RunningAppProcessInfo p) throws IllegalAccessException {
        if(processFlags.getInt(p)!=0 || processFocused.getBoolean(p)) return false;
        // API 37: a service bound to a top app (including APP_KEEP), service, or cached empty.
        int state=processState.getInt(p);
        return state==3 || state==10 || state==19;
    }

    boolean foregroundService(int appUid) throws ReflectiveOperationException,java.io.IOException {
        List<?> records=(List<?>)services.invoke(am,1024,0);
        if(records.size()>=1024) throw new java.io.IOException("Incomplete service snapshot");
        for(Object entry:records) {
            ActivityManager.RunningServiceInfo s=(ActivityManager.RunningServiceInfo)entry;
            if(s.uid==appUid && s.foreground) return true;
        }
        return false;
    }

    void hold(int pid, Binder token, boolean value) throws Exception {
        important.invoke(am,token,pid,value,ProcessHold.REASON);
    }

    void stop(String pkg) throws Exception {
        amClass.getMethod("forceStopPackage",String.class,int.class).invoke(am,pkg,0);
    }
}
