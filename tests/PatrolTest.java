package dev.forstnova.quiet;

import android.app.ActivityManager;
import android.app.ActivityManager.RecentTaskInfo;
import android.app.ActivityManager.RunningAppProcessInfo;
import android.app.ActivityManager.RunningTaskInfo;
import android.app.ActivityThread;
import android.app.IActivityManager;
import android.app.TaskStackListener;
import android.content.ComponentName;
import android.content.pm.ApplicationInfo;
import android.media.session.ISessionManager;
import android.media.session.MediaSession.Token;
import java.io.IOException;
import java.util.*;

/** Deterministic patrol tests using the real Platform adapter and mutable service snapshots. */
public final class PatrolTest {
    private static final String APP = "org.test.idle";
    private static final int UID = 11101;
    private static final IActivityManager AM = ActivityManager.getService();
    private static final Map<String, ApplicationInfo> APPS = ActivityThread.getPackageManager().apps;
    private static final Set<String> locks = new HashSet<>(), services = new HashSet<>();
    private static Platform os;
    private static String scenario;
    private static int assertions;

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(scenario + ": " + message);
        assertions++;
    }

    private static void reset(String name) {
        scenario = name;
        AM.recent.clear();
        AM.running.clear();
        AM.stopped.clear();
        AM.stack.clear();
        APPS.clear();
        locks.clear();
        services.clear();
        ISessionManager.active.clear();
        top("com.android.launcher", true, true);
    }

    private static RunningTaskInfo top(String pkg, boolean visible, boolean focused) {
        RunningTaskInfo task = new RunningTaskInfo();
        task.topActivity = new ComponentName(pkg);
        task.isVisible = visible;
        task.isFocused = focused;
        AM.stack.add(task);
        return task;
    }

    private static RunningAppProcessInfo app(String pkg, int uid) {
        APPS.put(pkg, new ApplicationInfo(uid, 0));
        RunningAppProcessInfo process = new RunningAppProcessInfo(500 + AM.running.size(), uid);
        AM.running.add(process);
        return process;
    }

    private static Patrol patrol() {
        return new Patrol(os, () -> new HashSet<>(locks), () -> new HashSet<>(services));
    }

    private static void tick(Patrol patrol, long now, String... stopped) throws Exception {
        patrol.tick(now, os.tasks());
        check(!patrol.status().contains("失败"), "t=" + now + " " + patrol.status());
        check(AM.stopped.equals(Arrays.asList(stopped)),
                "t=" + now + " expected stops " + Arrays.toString(stopped) + ", got " + AM.stopped);
    }

    private static void cadence() throws Exception {
        reset("two full samples / stable process set");
        app(APP, UID).importance = 300;
        AM.running.add(new RunningAppProcessInfo(700, UID));
        int[] reads = {0};
        Patrol p = new Patrol(os, () -> {
            reads[0]++;
            return locks;
        }, Collections::emptySet);
        tick(p, 30000);
        Collections.reverse(AM.running);
        tick(p, 30001);
        tick(p, 59999);
        check(reads[0] == 1, "ordinary ticks should not reread locks");
        tick(p, 60000, APP);
        check(reads[0] == 3, "second scan must recheck locks before stopping");

        reset("lazy service lookup");
        int[] lookups = {0};
        Patrol lazy = new Patrol(os, () -> locks, () -> {
            lookups[0]++;
            return services;
        });
        tick(lazy, 30000);
        check(lookups[0] == 0, "no critical-service lookup without candidates");
        app(APP, UID);
        services.add(APP);
        tick(lazy, 60000);
        tick(lazy, 90000);
        check(lookups[0] > 0, "service protection not consulted");
        services.clear();
        tick(lazy, 120000);
        tick(lazy, 150000, APP);
    }

    private static void interrupted() throws Exception {
        reset("short-lived recent card between patrols");
        app(APP, UID);
        Patrol p = patrol();
        tick(p, 30000);
        AM.recent.add(new RecentTaskInfo(1, APP, false));
        tick(p, 30400);
        AM.recent.clear();
        tick(p, 30800);
        tick(p, 60000);
        tick(p, 90000, APP);

        reset("changing, disappearing and reappearing process groups");
        RunningAppProcessInfo main = app(APP, UID);
        RunningAppProcessInfo push = new RunningAppProcessInfo(800, UID);
        p = patrol();
        tick(p, 30000);
        AM.running.add(push);
        tick(p, 60000);
        AM.running.remove(main);
        tick(p, 90000);
        push.pid = 801;
        tick(p, 120000);
        AM.running.clear();
        tick(p, 150000);
        AM.running.add(push);
        tick(p, 180000);
        tick(p, 210000, APP);

        reset("package replaced under the same PID");
        main = app(APP, UID);
        p = patrol();
        tick(p, 30000);
        main.uid = UID + 1;
        APPS.put(APP, new ApplicationInfo(main.uid, 0));
        tick(p, 60000);
        tick(p, 90000, APP);
    }

    private static void exclusions() throws Exception {
        reset("only the unprotected user-0 app may stop");
        app(APP, UID);
        app("org.test.system", 11201);
        APPS.get("org.test.system").flags = ApplicationInfo.FLAG_SYSTEM;
        app("org.test.update", 11202);
        APPS.get("org.test.update").flags = ApplicationInfo.FLAG_UPDATED_SYSTEM_APP;
        app("org.test.stock", 11203);
        APPS.get("org.test.stock").sourceDir = "/my_stock/del-app/Stock/Stock.apk";
        app("org.test.shared", 11204);
        APPS.put("org.test.alias", new ApplicationInfo(11204, 0));
        app("org.test.low", 9999);
        app("org.test.work", 1011205);
        app("com.oplus.component", 11206);
        app("com.coloros.alarmclock", 11207);
        app("com.topjohnwu.magisk", 11208);
        app("org.test.locked", 11209);
        locks.add("org.test.locked");
        app("org.test.ime", 11210);
        services.add("org.test.ime");
        app("org.test.recent", 11211);
        AM.recent.add(new RecentTaskInfo(2, "org.test.recent", false));
        app("org.test.visible", 11212);
        top("org.test.visible", true, false);
        app("org.test.focused", 11213);
        top("org.test.focused", false, true);
        app("org.test.base", 11214);
        app("org.test.real", 11215);
        app("org.test.owner", 11216);
        RunningTaskInfo hosted = top("org.test.overlay", true, false);
        hosted.displayId = 10101;
        hosted.baseActivity = new ComponentName("org.test.base");
        hosted.realActivity = new ComponentName("org.test.real");
        hosted.effectiveUid = 11216;
        app("me.weishu.kernelsu", 11217);
        app("moe.shizuku.privileged.api", 11218);
        app("com.omarea.vtools", 11219);
        int chatUid=11230;
        for(String pkg:PushApps.PROTECTED) app(pkg,chatUid++);
        app("com.smartvpn.client", 11222);
        int uid = 11300;
        for (int importance : new int[]{0, 100, 125, 200, 230, 299, 301, 350, 399, 401, 1000}) {
            app("org.test.priority" + importance, uid);
            RunningAppProcessInfo sibling = new RunningAppProcessInfo(2000 + importance, uid++);
            sibling.importance = importance;
            AM.running.add(sibling);
        }
        Patrol p = patrol();
        tick(p, 30000);
        tick(p, 60000, APP);
    }

    // After the slower service query, inject changes at the start of the final lock read.
    private static void race(String name, Runnable change) throws Exception {
        reset("recheck " + name);
        app(APP, UID);
        int[] reads = {0};
        Patrol p = new Patrol(os, () -> {
            if (++reads[0] == 3) change.run();
            return new HashSet<>(locks);
        }, Collections::emptySet);
        tick(p, 30000);
        tick(p, 60000);
        check(reads[0] == 3, "did not reach final check");
    }

    private static void races() throws Exception {
        race("lock", () -> locks.add(APP));
        race("media session starts before final check", () -> ISessionManager.active.add(new Token(UID)));
        reset("no-card playback during patrol");
        app(APP, UID);
        ISessionManager.active.add(new Token(UID));
        Patrol media = patrol();
        tick(media, 30000);
        tick(media, 60000);
        ISessionManager.active.clear();
        tick(media, 90000);
        tick(media, 120000, APP);
        race("new card", () -> AM.recent.add(new RecentTaskInfo(3, APP, false)));
        race("visible activity", () -> top(APP, true, false));
        race("foreground service", () -> AM.running.get(0).importance = 125);
        race("death", AM.running::clear);
        race("new child", () -> AM.running.add(new RunningAppProcessInfo(900, UID)));
        race("uninstall", () -> APPS.remove(APP));
        race("replacement", () -> APPS.put(APP, new ApplicationInfo(UID + 1, 0)));
        race("UID sharing", () -> APPS.put("org.test.alias", new ApplicationInfo(UID, 0)));

        reset("critical service enabled before final service query");
        app(APP, UID);
        int[] lookups = {0};
        Patrol serviceRace = new Patrol(os, Collections::emptySet, () -> {
            if (++lookups[0] == 3) services.add(APP);
            return new HashSet<>(services);
        });
        tick(serviceRace, 30000);
        tick(serviceRace, 60000);
        check(lookups[0] == 3, "did not refresh critical services before stopping");

        reset("separate recheck per package");
        app(APP, UID);
        app("org.test.second", UID + 1);
        Patrol p = new Patrol(os, () -> {
            if (!AM.stopped.isEmpty()) locks.addAll(APPS.keySet());
            return new HashSet<>(locks);
        }, Collections::emptySet);
        tick(p, 30000);
        p.tick(60000, os.tasks());
        check(!p.status().contains("失败") && AM.stopped.size() == 1 && locks.size() == 2,
                "second target was not independently rechecked: " + AM.stopped);
    }

    private static void failure(int failedRead, boolean service) throws Exception {
        reset("failed " + (service ? "service" : "lock") + " read " + failedRead);
        app(APP, UID);
        int[] reads = {0};
        Patrol.Protection faulty = () -> {
            if (++reads[0] == failedRead) throw new IOException(scenario);
            return Collections.emptySet();
        };
        Patrol p = service ? new Patrol(os, Collections::emptySet, faulty)
                           : new Patrol(os, faulty, Collections::emptySet);
        tick(p, 30000);
        p.tick(60000, os.tasks());
        check(p.status().contains("失败") && AM.stopped.isEmpty(), "failure must abort patrol visibly");
        p.tick(89999, os.tasks());
        check(reads[0] == failedRead && AM.stopped.isEmpty(), "no retry before next period");
        tick(p, 90000);
        tick(p, 120000, APP);
    }

    public static void main(String[] args) throws Exception {
        os = new Platform();
        os.listen(new TaskStackListener() {
            @Override public void onTaskStackChanged() {} // Sampling is driven by tick().
            @Override public void onTaskRemoved(int id) { throw new AssertionError("unexpected removal " + id); }
        });
        cadence();
        interrupted();
        exclusions();
        races();
        for (int failedRead : new int[]{2, 3}) {
            failure(failedRead, false);
            failure(failedRead, true);
        }
        System.out.println("QuietTasks patrol passed, " + assertions + " assertions");
    }
}
