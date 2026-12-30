package dev.forstnova.quiet;

import android.app.ActivityManager;
import android.app.ActivityManager.RecentTaskInfo;
import android.app.ActivityManager.RunningAppProcessInfo;
import android.app.ActivityManager.RunningTaskInfo;
import android.app.ActivityThread;
import android.app.IActivityManager;
import android.content.ComponentName;
import android.content.pm.ApplicationInfo;
import android.media.session.ISessionManager;
import android.media.session.MediaSession.Token;
import android.os.IBinder;
import android.os.SystemClock;
import com.oplus.oiface.IOIfaceInternalService;
import static android.media.AudioSystem.tracks;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Run the real daemon and listener against deterministic user-0 task and process snapshots. */
public final class Regression {
    private static final String PKG = "org.test.app";
    private static final int UID = 11001;
    private static final IActivityManager AM = ActivityManager.getService();
    private static final ComponentName HOME = new ComponentName("com.android.launcher");
    private static final Map<String, ApplicationInfo> APPS = ActivityThread.getPackageManager().apps;
    private static final Queue<SystemClock.Step> steps = new ArrayDeque<>();
    private static Path root, dir;
    private static int assertions;

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(dir.getFileName() + ": " + message);
        assertions++;
    }

    private static void write(String file, String data) throws IOException {
        Files.write(dir.resolve(file), data.getBytes(StandardCharsets.UTF_8));
    }

    private static void status(String... rows) throws IOException {
        List<String> actual = Files.readAllLines(dir.resolve("status"), StandardCharsets.UTF_8);
        String header = "静驻运行中 · 自动管理 · 当前 " + rows.length + " 个应用";
        check(actual.size() == rows.length + 2 && actual.get(0).equals(header)
                && actual.get(1).startsWith("后台巡检 · 每 30 秒 · 待复核 0")
                && new HashSet<>(actual.subList(2, actual.size())).equals(new HashSet<>(Arrays.asList(rows))),
                "expected " + header + " " + Arrays.toString(rows) + ", got " + actual);
    }

    private static void released() {
        check(AM.holds.isEmpty(), "left held PIDs " + AM.holds.keySet());
        check(tracks.isEmpty(), "left muted tracks " + tracks);
        check(KeepDisplay.parked.isEmpty(), "left displays " + KeepDisplay.parked);
    }

    private static void start(String name) throws IOException {
        dir = Files.createDirectory(root.resolve(name));
        APPS.clear();
        IOIfaceInternalService.catalog=new String[0];
        IOIfaceInternalService.calls=0;
        ISessionManager.active.clear();
        AM.running.clear();
        AM.recent.clear();
        AM.stopped.clear();
        AM.releases.clear();
        AM.top.topActivity = HOME;
        AM.stack.clear();
        AM.stack.add(AM.top);
        KeepDisplay.focused.clear();
        KeepDisplay.attempts.clear();
        KeepDisplay.afterTransfer=null;
    }

    private static RecentTaskInfo install(String pkg, int uid, int task, boolean visible) {
        APPS.put(pkg, new ApplicationInfo(uid, 0));
        AM.running.add(new RunningAppProcessInfo(task + 1000, uid));
        RecentTaskInfo entry = new RecentTaskInfo(task, pkg, visible);
        AM.recent.add(entry);
        return entry;
    }

    private static RecentTaskInfo installGame(String pkg, int uid, int task, boolean visible) {
        RecentTaskInfo entry=install(pkg,uid,task,visible);
        APPS.get(pkg).category=ApplicationInfo.CATEGORY_GAME;
        return entry;
    }

    private static void remove(RecentTaskInfo task) {
        check(AM.recent.remove(task), "task not present: " + task.persistentId);
        AM.listener.onTaskRemoved(task.persistentId);
    }

    // Each worker sleep advances the fake monotonic clock by exactly 400 ms.
    private static void after(int ticks, SystemClock.Step step) {
        for (int i = 1; i < ticks; i++) steps.add(() -> {});
        steps.add(step);
    }

    private static void run() throws Exception {
        SystemClock.next = () -> steps.remove().run();
        Quiet.main(new String[]{"run", dir.toString()});
        check(steps.isEmpty() && !Files.exists(dir.resolve("pid")), "incomplete worker shutdown");
        released();
    }

    private static void eligibility() throws Exception {
        start("eligibility");
        RecentTaskInfo old = install(PKG, UID, 11, false);
        AM.running.add(new RunningAppProcessInfo(301, UID));
        install("org.test.system", 11002, 12, false);
        APPS.get("org.test.system").flags = ApplicationInfo.FLAG_SYSTEM;
        install("org.test.update", 11003, 13, false);
        APPS.get("org.test.update").flags = ApplicationInfo.FLAG_UPDATED_SYSTEM_APP;
        install("org.test.shared", 11004, 14, false);
        APPS.put("org.test.alias", new ApplicationInfo(11004, 0));
        install("org.test.low", 9999, 15, false);
        install("org.test.profile", 11006, 16, false).userId = 10;
        install("org.test.stale", 11007, 17, false).effectiveUid = 11008;
        install("org.test.gone", 11009, 18, false);
        APPS.remove("org.test.gone");
        String oldLine = PKG + " KMS 后台 静音 保活进程 2";
        steps.add(() -> {
            status(oldLine);
            check(AM.holds.keySet().equals(new HashSet<>(Arrays.asList(1011, 301)))
                    && tracks.keySet().equals(AM.holds.keySet()), "eligible task and push process only");
            check(KeepDisplay.attempts.isEmpty(), "do not park old background tasks at boot");
            for (RecentTaskInfo task : new ArrayList<>(AM.recent)) if (task != old) remove(task);
            installGame("org.test.newapp", 11010, 19, true);
        });
        steps.add(() -> {
            status(oldLine, "org.test.newapp KMSG 前台 保活进程 1");
            check(AM.holds.containsKey(1019) && !tracks.containsKey(1019), "adopt new install while running");
            AM.recent.get(1).isVisible = false;
        });
        steps.add(() -> {
            status(oldLine, "org.test.newapp KMSG 挂机 静音 保活进程 1");
            check(KeepDisplay.parked.keySet().equals(Collections.singleton(19)), "park only the recent transition");
            APPS.remove("org.test.newapp");
            remove(AM.recent.get(1));
        });
        after(6, () -> {
            status(oldLine);
            check(AM.stopped.isEmpty() && !AM.holds.containsKey(1019) && !tracks.containsKey(1019)
                    && KeepDisplay.parked.isEmpty(), "uninstall or excluded-task removal must not force-stop");
            install("org.test.newapp", 11011, 20, false);
        });
        steps.add(() -> {
            status(oldLine, "org.test.newapp KMS 后台 静音 保活进程 1");
            check(tracks.get(1020) == 11011 && !tracks.containsKey(1019), "reinstall must use new UID only");
            APPS.put("org.test.newapp", new ApplicationInfo(11012, 0));
            remove(AM.recent.get(1));
        });
        after(6, () -> {
            status(oldLine);
            check(AM.stopped.isEmpty(), "a replacement package cannot inherit a pending force-stop");
            write("stop", "");
        });
        run();
    }

    private static void lifecycle() throws Exception {
        start("lifecycle");
        RecentTaskInfo first = installGame(PKG, UID, 41, true);
        RecentTaskInfo second = new RecentTaskInfo(42, PKG, false);
        AM.recent.add(second);
        AM.running.add(new RunningAppProcessInfo(302, UID));
        AM.running.add(new RunningAppProcessInfo(303, 11002));
        Map<Integer, IBinder> before = new HashMap<>();
        steps.add(() -> {
            check(AM.holds.keySet().equals(new HashSet<>(Arrays.asList(1041, 302))),
                    "keep main and push, exclude process with no recent task");
            check(tracks.isEmpty(), "one visible task prevents muting");
            first.isVisible = false;
        });
        steps.add(() -> {
            status(PKG + " KMSG 多任务 静音 保活进程 2");
            check(tracks.size() == 2 && tracks.get(1041) == UID && tracks.get(302) == UID, "mute both processes");
            check(KeepDisplay.attempts.isEmpty(), "never choose between two tasks");
            remove(first);
        });
        steps.add(() -> {
            check(AM.stopped.isEmpty() && AM.holds.size() == 2, "another task remains");
            // Ordinary return to HOME: the last task disappears without a corresponding callback.
            AM.recent.remove(second);
        });
        after(6, () -> {
            released();
            status();
            check(AM.stopped.isEmpty(), "ordinary return must not force-stop");
            first.isVisible = true;
            AM.recent.add(first);
        });
        steps.add(() -> {
            check(tracks.isEmpty() && AM.holds.size() == 2, "active foreground task");
            remove(first); // finishAndRemoveTask while visible, with HOME now on top.
        });
        after(6, () -> {
            check(AM.stopped.isEmpty(), "foreground exit to launcher is not a manual swipe");
            released();
            AM.recent.add(first);
        });
        steps.add(() -> {
            first.isVisible = false;
            first.baseActivity = null;
        });
        steps.add(() -> {
            check(KeepDisplay.attempts.isEmpty(), "never move a recent task with no live activity");
            first.baseActivity = first.realActivity;
            first.isVisible = true;
        });
        steps.add(() -> first.isSleeping = true);
        steps.add(() -> {
            check(KeepDisplay.attempts.isEmpty(), "locking the screen must not transfer a foreground task");
            first.isSleeping = false;
        });
        steps.add(() -> {
            AM.recent.remove(first);
            AM.recent.add(second);
        });
        steps.add(() -> {
            check(KeepDisplay.attempts.isEmpty(), "different task ID cannot inherit a foreground transition");
            AM.recent.remove(second);
            AM.recent.add(first);
        });
        steps.add(() -> {
            before.putAll(AM.holds);
            first.isVisible = false;
        });
        steps.add(() -> {
            check(PKG.equals(KeepDisplay.parked.get(41)), "park live hidden task");
            check(tracks.containsValue(UID) && AM.holds.equals(before), "keep priority while muting");
            AM.running.add(new RunningAppProcessInfo(304, UID));
        });
        steps.add(() -> {
            check(AM.holds.size() == 3 && tracks.get(304) == UID, "new push process inherits keep and mute");
            write("request", "restore " + PKG);
        });
        steps.add(() -> {
            check(Files.readAllLines(dir.resolve("reply")).equals(Collections.singletonList("OK")),
                    "restore request failed");
            check(KeepDisplay.focused.equals(Collections.singletonList(41)), "restore with focus");
            check(tracks.isEmpty(), "restore foreground audio");
            first.isVisible = false;
        });
        steps.add(() -> {
            // The old process died and its Binder hold vanished before the PID was reused.
            check(AM.holds.remove(302) != null, "push PID held before reuse");
            AM.running.removeIf(p -> p.pid == 302);
            AM.running.add(new RunningAppProcessInfo(302, 11002));
            AM.releases.clear();
            AM.top.topActivity = new ComponentName("org.test.other");
            remove(first);
        });
        after(6, () -> {
            Collections.sort(AM.releases);
            check(AM.releases.equals(Arrays.asList(304, 1041)), "do not release a reused PID");
            check(AM.stopped.isEmpty(), "non-launcher removal");
            released();
            write("stop", "");
        });
        run();
    }

    private static void stopped(String... packages) {
        check(AM.stopped.size() == packages.length
                && new HashSet<>(AM.stopped).equals(new HashSet<>(Arrays.asList(packages))),
                "expected stops " + Arrays.toString(packages) + ", got " + AM.stopped);
    }

    private static RunningAppProcessInfo process(int pid, int uid, String name) {
        RunningAppProcessInfo p = new RunningAppProcessInfo(pid, uid);
        p.processName = name;
        AM.running.add(p);
        return p;
    }

    private static void wechatMiniPrograms() throws Exception {
        start("wechat-mini-programs");
        String wechat = "com.tencent.mm";
        RecentTaskInfo task = install(wechat, UID, 91, true);
        AM.running.get(0).processName = wechat;
        install(PKG, 11002, 92, false);
        AM.running.get(1).processName = PKG;
        process(901, UID, wechat + ":push");
        process(902, UID, wechat + ":appbrand");
        process(903, UID, wechat + ":appbrand0:child");
        // AMS attributes this isolated WebView process to the hosting app.
        process(904, UID, "com.google.android.webview:sandboxed_process0:org.chromium.content.app.SandboxedProcessService0:0");
        process(905, UID, wechat + ":tools");
        process(906, UID, wechat + ":appbrand12");
        process(907, UID, wechat + ":appbrand0").importance = 100;
        // The other app's UID wins even if a process has the exact WeChat child name.
        process(912, 11002, wechat + ":appbrand3");
        String other = PKG + " KMS 后台 静音 保活进程 2";
        String active = wechat + " KM 推送保护 前台 保活进程 6";
        String hidden = wechat + " KM 推送保护 后台 静音 保活进程 6";
        Set<Integer> expected = new HashSet<>(Arrays.asList(1091, 901, 902, 903, 904, 905, 1092, 912));
        Map<Integer, IBinder> before = new HashMap<>();
        steps.add(() -> {
            status(active + " 小程序系统管理 2", other);
            check(AM.holds.keySet().equals(expected), "only exact numeric WeChat children bypass priority");
            check(tracks.keySet().equals(new HashSet<>(Arrays.asList(1092, 912))), "foreground WeChat audio");
            before.putAll(AM.holds);
            task.isVisible = false;
        });
        steps.add(() -> {
            parked();
            status(hidden + " 小程序系统管理 2", other);
            check(AM.holds.equals(before) && task.displayId==0, "background WeChat holds on primary");
            check(tracks.size() == 10 && tracks.get(906) == UID && tracks.get(907) == UID
                    && tracks.get(912) == 11002, "mini programs still follow the owning app's mute state");
            // Both old processes died. Android discarded the tools hold before reusing both PIDs.
            check(AM.holds.remove(905) == before.get(905), "previous tools token");
            AM.running.removeIf(p -> p.pid == 905 || p.pid == 907);
            process(905, UID, wechat + ":appbrand9");
            process(907, UID, wechat + ":tools");
            expected.remove(905);
            expected.add(907);
        });
        steps.add(() -> {
            status(hidden + " 小程序系统管理 2", other);
            check(AM.holds.keySet().equals(expected) && AM.releases.isEmpty(),
                    "same-UID reuse must not transfer the old hold to the new mini program");
            AM.running.removeIf(p -> p.pid == 905 || p.pid == 906);
        });
        steps.add(() -> {
            status(hidden, other);
            check(tracks.keySet().equals(expected), "remove stale audio and omit zero mini-program count");
            task.isVisible = true;
        });
        steps.add(() -> {
            parked();
            status(active, other);
            check(tracks.size() == 2 && !tracks.containsValue(UID), "return to primary restores WeChat audio");
            process(909, UID, wechat + ":appbrand1");
        });
        steps.add(() -> {
            status(active + " 小程序系统管理 1", other);
            check(!AM.holds.containsKey(909) && !tracks.containsKey(909), "new foreground mini program");
            task.isVisible = false;
        });
        steps.add(() -> {
            parked();
            check(KeepDisplay.attempts.isEmpty(),"never allocate displays for WeChat");
            status(hidden + " 小程序系统管理 1", other);
            stopped();
            check(tracks.get(909) == UID && AM.holds.keySet().equals(expected), "new background mini program");
            check(AM.holds.get(1091) == before.get(1091) && AM.holds.get(901) == before.get(901),
                    "main and push priority tokens must stay intact");
            AM.running.removeIf(p -> p.pid == 909);
            process(909, 11002, wechat + ":appbrand1");
            remove(task);
        });
        steps.add(() -> {
            stopped();
            parked();
            status(PKG + " KMS 后台 静音 保活进程 3");
            check(AM.holds.keySet().equals(new HashSet<>(Arrays.asList(1092, 912, 909)))
                    && tracks.keySet().equals(AM.holds.keySet()) && tracks.get(909) == 11002,
                    "manual cleanup must preserve the other app and its recycled PID");
            write("stop", "");
        });
        run();
        stopped();
    }

    private static void swipeMessaging() throws Exception {
        start("push-release");
        int id = 300;
        for (String name : PushApps.PROTECTED) {
            install(name, UID + id, id, false);
            process(4000 + id, UID + id, name + ":push");
            id++;
        }
        String other = "com.tencent.mobileqq.clone";
        install(other, UID + id, id, false);
        steps.add(() -> {
            check(AM.holds.size()==PushApps.PROTECTED.size()*2+1, "clients held before swipe");
            for (RecentTaskInfo card : new ArrayList<>(AM.recent)) remove(card);
        });
        after(6, () -> {
            stopped(other);
            released();
            status();
            write("stop", "");
        });
        run();
    }

    private static void media() throws Exception {
        start("background-media");
        String nova="com.novaplayer.app", youtube="com.google.android.youtube", tg="org.telegram.group";
        RecentTaskInfo music=install(nova, UID, 101, true);
        RecentTaskInfo video=install(youtube, UID+1, 102, true);
        RecentTaskInfo chat=install(tg, UID+2, 103, true);
        APPS.get(tg).category=ApplicationInfo.CATEGORY_SOCIAL;
        install("org.test.music", UID+3, 104, false);
        APPS.get("org.test.music").category=ApplicationInfo.CATEGORY_AUDIO;
        install("org.test.movie", UID+4, 105, false);
        APPS.get("org.test.movie").category=ApplicationInfo.CATEGORY_VIDEO;
        install("org.test.game", UID+5, 106, false);
        APPS.get("org.test.game").category=ApplicationInfo.CATEGORY_GAME;
        ISessionManager.active.add(new Token(UID+5));
        install("org.telegram.group.clone", UID+6, 107, false);
        RecentTaskInfo unknown=install(PKG, UID+7, 108, true);
        process(2201,UID+7,PKG+":player");
        Set<Integer> ordinary=new HashSet<>(Arrays.asList(1106,1107));
        Set<Integer> muted=new HashSet<>(Arrays.asList(1106,1107,1108,2201));
        steps.add(() -> {
            check(tracks.keySet().equals(ordinary),"categories, game session and exact package matching");
            music.isSleeping=true;
            video.isVisible=false;
            chat.isVisible=false;
            unknown.isVisible=false;
        });
        steps.add(() -> {
            parked();
            check(tracks.keySet().equals(muted),"screen off, background players and a plain audio track");
            check(AM.holds.size()==9,"keep all background clients");
            music.isSleeping=false;
        });
        steps.add(() -> {
            check(tracks.keySet().equals(muted),"unlocking back to the foreground player");
            music.isVisible=false;
            process(2202,UID+2,tg+":player");
            ISessionManager.active.add(new Token(UID+7));
            ISessionManager.active.add(new Token(UID+7));
        });
        steps.add(() -> {
            parked();
            check(tracks.keySet().equals(ordinary),"restore already muted main and player on background session");
            check(AM.holds.containsKey(2202),"new Telegram player held");
            List<String> rows=Files.readAllLines(dir.resolve("status"));
            check(rows.contains(nova+" KMS 后台 媒体应用放行 保活进程 1"),"background music");
            check(rows.contains(tg+" KM 推送保护 后台 媒体应用放行 保活进程 2"),"background Telegram");
            check(rows.contains(PKG+" KMS 后台 媒体会话放行 保活进程 2"),"live session status");
            ISessionManager.active.remove(1);
            process(2203,UID+7,PKG+":child");
        });
        steps.add(() -> {
            check(tracks.keySet().equals(ordinary),"second session remains active for all children");
            remove(chat);
            ISessionManager.active.clear();
            muted.add(2203);
        });
        steps.add(() -> {
            parked();
            check(KeepDisplay.attempts.isEmpty(),"no APP_KEEP attempts for media clients");
            stopped();
            check(tracks.keySet().equals(muted),"last session gone restores normal background policy");
            ISessionManager.active.add(new Token(UID+7));
        });
        steps.add(() -> {
            check(tracks.keySet().equals(ordinary),"resume without a foreground transition");
            remove(unknown);
        });
        steps.add(() -> {
            stopped(PKG);
            check(tracks.keySet().equals(ordinary),"active session does not exempt a manual swipe");
            write("stop","");
        });
        run();
    }

    private static void bulkRemoval() throws Exception {
        start("bulk");
        RecentTaskInfo first = install(PKG, UID, 51, false);
        RecentTaskInfo second = install("org.test.b", 11002, 52, false);
        install("org.test.c", 11003, 53, false);
        RecentTaskInfo system = install("org.test.system", 11004, 54, false);
        APPS.get("org.test.system").flags = ApplicationInfo.FLAG_SYSTEM;
        RunningTaskInfo virtual = new RunningTaskInfo();
        virtual.displayId = 10;
        virtual.topActivity = new ComponentName("org.test.virtual");
        AM.stack.add(0, virtual); // HOME is first on display 0 but not first overall.
        steps.add(() -> {
            stopped();
            check(tracks.size() == 3, "mute eligible apps only");
            remove(system);
            remove(first);
            remove(second);
            AM.listener.onTaskRemoved(51);
            AM.listener.onTaskRemoved(52);
        });
        steps.add(() -> {
            stopped(PKG, "org.test.b");
            status("org.test.c KMS 后台 静音 保活进程 1");
            check(AM.holds.keySet().equals(Collections.singleton(1053))
                    && tracks.keySet().equals(AM.holds.keySet()), "retain untouched card");
            write("stop", "");
        });
        run();
        stopped(PKG, "org.test.b");
    }

    private static void callbackTiming() throws Exception {
        start("callback-timing");
        RecentTaskInfo early = install("org.test.early", 11001, 71, false);
        RecentTaskInfo late = install("org.test.late", 11002, 72, false);
        RecentTaskInfo expiredEarly = install("org.test.expiredearly", 11003, 73, false);
        RecentTaskInfo expiredLate = install("org.test.expiredlate", 11004, 74, false);
        RecentTaskInfo unrelated = install("org.test.unrelated", 11005, 75, false);
        RecentTaskInfo revived = install("org.test.revived", 11006, 76, false);
        steps.add(() -> {
            AM.listener.onTaskRemoved(71);
            AM.listener.onTaskRemoved(73);
            AM.recent.remove(late);
            AM.recent.remove(expiredLate);
            AM.recent.remove(unrelated);
            AM.recent.remove(revived);
            AM.listener.onTaskRemoved(999);
        });
        after(2, () -> {
            stopped();
            AM.recent.remove(early);
            AM.listener.onTaskRemoved(72);
            revived.isVisible = true;
            AM.recent.add(revived);
            AM.listener.onTaskRemoved(76);
        });
        steps.add(() -> {
            stopped("org.test.early", "org.test.late");
            check(AM.holds.containsKey(1076) && !tracks.containsKey(1076),
                    "stale callback cannot stop a reopened app");
        });
        after(4, () -> {
            AM.recent.remove(expiredEarly);
            AM.listener.onTaskRemoved(74);
            AM.recent.remove(revived);
        });
        after(6, () -> {
            stopped("org.test.early", "org.test.late");
            status();
            write("stop", "");
        });
        run();
    }

    private static void parked(Integer... ids) {
        check(KeepDisplay.parked.keySet().equals(new HashSet<>(Arrays.asList(ids))),
                "expected displays for " + Arrays.toString(ids) + ", got " + KeepDisplay.parked);
    }

    private static void queue() throws Exception {
        start("queue");
        RecentTaskInfo a = installGame("org.test.a", 11001, 61, true);
        RecentTaskInfo b = installGame("org.test.b", 11002, 62, false);
        RecentTaskInfo c = installGame("org.test.c", 11003, 63, false);
        // E occurs before D in recents but D enters the queue first.
        RecentTaskInfo e = installGame("org.test.e", 11005, 65, false);
        RecentTaskInfo d = installGame("org.test.d", 11004, 64, false);
        steps.add(() -> {
            parked();
            a.isVisible = false;
            b.isVisible = true;
        });
        steps.add(() -> {
            parked(61);
            b.isVisible = false;
            c.isVisible = true;
        });
        steps.add(() -> {
            parked(61, 62);
            c.isVisible = false;
            d.isVisible = true;
        });
        steps.add(() -> {
            parked(61, 62, 63);
            d.isVisible = false;
            e.isVisible = true;
        });
        steps.add(() -> {
            parked(61, 62, 63);
            e.isVisible = false;
        });
        steps.add(() -> {
            status("org.test.a KMSG 挂机 静音 保活进程 1", "org.test.b KMSG 挂机 静音 保活进程 1",
                    "org.test.c KMSG 挂机 静音 保活进程 1", "org.test.d KMSG 排队 静音 保活进程 1",
                    "org.test.e KMSG 排队 静音 保活进程 1");
            check(AM.holds.size() == 5 && tracks.size() == 5, "queued apps remain held and muted");
            a.displayId = 0;
            a.isVisible = true;
        });
        steps.add(() -> {
            parked(62, 63, 64);
            check(!tracks.containsKey(1061) && tracks.size() == 4, "return to primary unmutes only A");
            a.isVisible = false;
        });
        steps.add(() -> {
            parked(62, 63, 64);
            remove(b);
        });
        steps.add(() -> {
            parked(63, 64, 65);
            stopped("org.test.b");
            check(KeepDisplay.attempts.equals(Arrays.asList(61, 62, 63, 64, 65)),
                    "FIFO promotion on return and swipe");
            a.isVisible = true;
        });
        steps.add(() -> {
            AM.top.topActivity = a.realActivity;
            AM.recent.remove(c);
        });
        steps.add(() -> {
            parked(64, 65);
            stopped("org.test.b");
            check(!tracks.containsKey(1061), "foreground A must leave the queue");
            write("stop", "");
        });
        run();
    }

    private static void gamesOnly() throws Exception {
        start("games-only");
        IOIfaceInternalService.catalog=new String[]{"org.test.oiface","org.test.chat","org.test.system"};
        RecentTaskInfo vpn=install("com.smartvpn.client",UID,201,true);
        RecentTaskInfo weather=install("com.coloros.weather2",UID+1,202,true);
        install("org.test.chat",UID+2,203,true);
        APPS.get("org.test.chat").category=ApplicationInfo.CATEGORY_SOCIAL;
        install("org.test.system",UID+3,204,true);
        APPS.get("org.test.system").flags=ApplicationInfo.FLAG_SYSTEM;
        installGame("org.test.declared",UID+4,205,true);
        install("org.test.oiface",UID+5,206,true);
        install("org.test.oldgame",UID+6,207,true);
        APPS.get("org.test.oldgame").flags=ApplicationInfo.FLAG_IS_GAME;
        installGame("org.test.last",UID+7,208,true);
        install("org.test.oiface.extra",UID+8,209,true);
        steps.add(() -> {
            parked();
            for(RecentTaskInfo t:AM.recent) t.isVisible=false;
        });
        steps.add(() -> {
            parked(205,206,207);
            check(vpn.displayId==0 && weather.displayId==0,"daily tasks must stay on primary");
            check(AM.holds.size()==8 && tracks.size()==8,"holds and audio cover ordinary clients too");
            check(KeepDisplay.attempts.equals(Arrays.asList(205,206,207)),"only actual games transfer");
            check(Files.readAllLines(dir.resolve("status")).contains("org.test.last KMSG 排队 静音 保活进程 1"),
                    "fourth game is queued");
            write("request","repark com.smartvpn.client 201");
            APPS.get("org.test.last").category=ApplicationInfo.CATEGORY_UNDEFINED;
            APPS.get("org.test.declared").category=ApplicationInfo.CATEGORY_UNDEFINED;
        });
        steps.add(() -> {
            parked(206,207);
            check(Files.readAllLines(dir.resolve("reply")).equals(Collections.singletonList("仅游戏允许使用虚拟屏")),
                    "ordinary task cannot enter by repark");
            check(KeepDisplay.focused.isEmpty(),"unpark reclassified client without stealing focus");
            check(KeepDisplay.attempts.size()==3 && IOIfaceInternalService.calls==1,
                    "reclassify waiting client and share one game list");
            APPS.get("org.test.oiface").category=ApplicationInfo.CATEGORY_AUDIO;
            remove(weather);
        });
        steps.add(() -> {
            parked(207);
            stopped("com.coloros.weather2");
            remove(vpn);
        });
        steps.add(() -> {
            stopped("com.coloros.weather2","com.smartvpn.client");
            check(KeepDisplay.attempts.size()==3,"no ordinary client consumes a freed slot");
            write("stop","");
        });
        run();
    }

    private static void gameCatalog() throws Exception {
        start("game-catalog");
        Games games=new Games();
        ApplicationInfo app=new ApplicationInfo(UID,0);
        IOIfaceInternalService.catalog=new String[]{PKG};
        games.refresh(0);
        check(games.allows(PKG,app),"ColorOS recognizes an uncategorized game");
        IOIfaceInternalService.catalog=new String[0];
        games.refresh(29999);
        check(IOIfaceInternalService.calls==1,"throttle vendor requests");
        games.refresh(30000);
        check(!games.allows(PKG,app),"refresh removes stale vendor classifications");
        IOIfaceInternalService.catalog=new String[]{PKG,"broken name"};
        games.refresh(60000);
        check(!games.allows(PKG,app) && games.status().contains("Invalid game package"),
                "invalid snapshot is reported, never partially applied");
        IOIfaceInternalService.catalog=null;
        games.refresh(90000);
        check(!games.allows(PKG,app) && games.status().contains("null game list"),
                "null vendor list cannot silently change mode");
        IOIfaceInternalService.catalog=new String[]{PKG};
        games.refresh(120000);
        check(games.allows(PKG,app) && games.status().isEmpty(),"healthy game list recovers");

        // Advance the vendor refresh clock one day without advancing the real device clock.
        int reads=IOIfaceInternalService.calls;
        for(long now=120400; now<=86520000; now+=400) {
            games.refresh(now);
            if(!games.allows(PKG,app) || games.allows(PKG+".other",app))
                throw new AssertionError("classification changed at "+now);
        }
        check(IOIfaceInternalService.calls-reads==2880,"one refresh per 30 seconds over simulated day");
    }

    private static void handoffRace() throws Exception {
        start("game-transfer-race");
        RecentTaskInfo first=installGame("org.test.first",UID,211,true);
        RecentTaskInfo second=installGame("org.test.second",UID+1,212,true);
        RecentTaskInfo third=installGame("org.test.third",UID+2,213,true);
        KeepDisplay.afterTransfer=() -> {
            APPS.get("org.test.second").category=ApplicationInfo.CATEGORY_VIDEO;
            APPS.put("org.test.shared",new ApplicationInfo(UID+2,0));
        };
        steps.add(() -> {
            first.isVisible=second.isVisible=third.isVisible=false;
        });
        steps.add(() -> {
            parked(211);
            check(KeepDisplay.attempts.equals(Collections.singletonList(211)),
                    "identity or category change during first transfer must block subsequent transfers");
        });
        steps.add(() -> {
            parked(211);
            check(second.displayId==0 && third.displayId==0 && AM.holds.size()==2,
                    "shared UID released and video retained on primary");
            stopped();
            write("stop","");
        });
        run();
    }

    private static void repark() throws Exception {
        start("module-update");
        RecentTaskInfo a = installGame(PKG, UID, 501, true);
        steps.add(() -> write("request","repark "+PKG+" 501"));
        steps.add(() -> {
            parked();
            check(!Files.readAllLines(dir.resolve("reply")).get(0).equals("OK"),"must not park a visible task");
            a.isVisible=false;
        });
        steps.add(() -> write("request","restore "+PKG));
        steps.add(() -> {
            parked();
            write("stop","");
        });
        run();
        start("repark-on-restart");
        installGame(PKG,UID,501,false);
        steps.add(() -> write("request","repark "+PKG+" 502"));
        steps.add(() -> {
            parked();
            check(!Files.readAllLines(dir.resolve("reply")).get(0).equals("OK"),"wrong previous task ID");
            write("request","repark "+PKG+" 501");
        });
        steps.add(() -> {
            parked(501);
            stopped();
            write("stop","");
        });
        run();
    }

    private static void displayFailure() throws Exception {
        start("display-failure");
        RecentTaskInfo a = installGame("org.test.a", 11001, 81, true);
        RecentTaskInfo b = installGame("org.test.b", 11002, 82, false);
        steps.add(() -> {
            KeepDisplay.reject.add(81);
            a.isVisible = false;
            b.isVisible = true;
        });
        steps.add(() -> {
            status("org.test.a KMSG 挂机失败 静音 保活进程 1", "org.test.b KMSG 前台 保活进程 1");
            parked();
            KeepDisplay.cancel.add(82);
            b.isVisible = false;
        });
        steps.add(() -> {
            parked();
            check(KeepDisplay.attempts.equals(Arrays.asList(81, 82)), "cancelled transfer leaked or retried");
            check(tracks.size() == 2 && AM.holds.size() == 2, "display errors should not lose mute or priority");
            a.isVisible = true;
        });
        steps.add(() -> a.isVisible = false);
        steps.add(() -> {
            parked(81);
            stopped();
            write("stop", "");
        });
        run();
    }

    public static void main(String[] args) throws Exception {
        root = Paths.get(args[0]);
        eligibility();
        lifecycle();
        wechatMiniPrograms();
        swipeMessaging();
        media();
        bulkRemoval();
        callbackTiming();
        queue();
        gamesOnly();
        gameCatalog();
        handoffRace();
        displayFailure();
        repark();
        System.out.println("QuietTasks host regressions passed, " + assertions + " assertions");
    }
}
