package dev.forstnova.quiet;

import android.app.ActivityManager;
import android.app.ActivityThread;
import android.app.IActivityManager;
import android.app.TaskStackListener;
import android.content.ComponentName;
import android.content.pm.ApplicationInfo;

/** One monotonic clock and one PID per scenario. No Android services are needed. */
public final class MiniProgramsTest {
    private static final String WECHAT = "com.tencent.mm";
    private static final String PREFIX = WECHAT + ":appbrand";
    private static int assertions;

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        assertions++;
    }

    private static void names() {
        for (String suffix : new String[]{"0", "1", "12", "007", "12345678901234567890"}) {
            check(MiniPrograms.matches(WECHAT, PREFIX + suffix), "missed numeric slot " + suffix);
        }
        for (String name : new String[]{WECHAT, WECHAT + ":push", WECHAT + ":tools", PREFIX,
                PREFIX + "-1", PREFIX + "+1", PREFIX + "١", PREFIX + "１", PREFIX + "1x",
                PREFIX + "0:child", PREFIX + "2 ", PREFIX + "2\n", "other." + PREFIX + "1",
                "comXtencent.mm:appbrand0", "com.tencentXmm:appbrand2", "com.tencent.mm:AppBrand0",
                "com.google.android.webview:sandboxed_process0"}) {
            check(!MiniPrograms.matches(WECHAT, name), "matched unrelated process " + name);
        }
        check(!MiniPrograms.matches("org.test.app", PREFIX + "3"), "wrong owner of matching name");
        check(!MiniPrograms.matches("org.test.app", "org.test.app:appbrand3"), "non-WeChat package");
    }

    private static void sample(MiniPrograms.Idle idle, long now, long start, long cpu,
                               boolean eligible, boolean due) {
        boolean result = idle.observe(now, start, cpu, eligible);
        check(result == due, "t=" + now + " startTicks=" + start + " cpuTicks=" + cpu
                + " eligible=" + eligible + " expected due=" + due + ", got " + result);
        if (result) idle.markHandled();
    }

    private static void threshold() {
        MiniPrograms.Idle idle = new MiniPrograms.Idle();
        // Fifteen CPU ticks per period is allowed. The initial absolute CPU count is immaterial.
        for (int i = 0; i <= 4; i++)
            sample(idle, 900_000L + i * 30_000L, 700, 100_000L + i * 15L, true, i == 4);

        idle = new MiniPrograms.Idle();
        sample(idle, 0, 700, 12, true, false);
        sample(idle, 30_000, 700, 12, true, false);
        sample(idle, 60_000, 700, 12, true, false);
        sample(idle, 105_000, 700, 12, true, false); // Exactly 45 seconds preserves continuity.
        sample(idle, 119_999, 700, 12, true, false);
        sample(idle, 120_000, 700, 12, true, true);
    }

    private static void busy() {
        MiniPrograms.Idle idle = new MiniPrograms.Idle();
        sample(idle, 0, 800, 100, true, false);
        sample(idle, 30_000, 800, 105, true, false);
        // A 16-tick increase makes this sample the new baseline, even at low average load.
        for (int i = 0; i <= 4; i++)
            sample(idle, 60_000L + i * 30_000L, 800, 121 + i, true, i == 4);
    }

    private static void interruption() {
        MiniPrograms.Idle idle = new MiniPrograms.Idle();
        for (int i = 0; i < 4; i++) sample(idle, i * 30_000L, 900, i, true, false);
        sample(idle, 120_000, 900, 4, false, false);
        for (int i = 0; i <= 4; i++)
            sample(idle, 150_000L + i * 30_000L, 900, 5 + i, true, i == 4);

        idle = new MiniPrograms.Idle();
        for (int i = 0; i < 4; i++) sample(idle, i * 30_000L, 900, i, true, false);
        // A gap of 45,001 ms cannot count as observed idle time.
        for (int i = 0; i <= 4; i++)
            sample(idle, 135_001L + i * 30_000L, 900, 4 + i, true, i == 4);
    }

    private static void processIdentity() {
        MiniPrograms.Idle idle = new MiniPrograms.Idle();
        for (int i = 0; i < 4; i++) sample(idle, i * 30_000L, 1000, 500 + i, true, false);
        // Same PID, new start time on the exact sample that would have qualified the old process.
        for (int i = 0; i <= 4; i++)
            sample(idle, 120_000L + i * 30_000L, 2000, 504 + i, true, i == 4);
        sample(idle, 270_000, 2000, 509, true, false);
        // Once handled, a busy period, loss of eligibility and a sampling gap must not rearm it.
        for (int i = 0; i <= 4; i++)
            sample(idle, 300_000L + i * 30_000L, 2000, 700 + i, true, false);
        sample(idle, 450_000, 2000, 705, false, false);
        for (int i = 0; i <= 4; i++)
            sample(idle, 480_000L + i * 30_000L, 2000, 706 + i, true, false);
        for (int i = 0; i <= 4; i++)
            sample(idle, 660_000L + i * 30_000L, 2000, 711 + i, true, false);
        // A later process using that PID gets its own observation period and one opportunity.
        for (int i = 0; i <= 4; i++)
            sample(idle, 810_000L + i * 30_000L, 3000, i, true, i == 4);
    }

    private static void eligibility() throws Exception {
        Platform os=new Platform();
        IActivityManager am=ActivityManager.getService();
        os.listen(new TaskStackListener() {
            @Override public void onTaskStackChanged() { }
            @Override public void onTaskRemoved(int id) { throw new AssertionError(id); }
        });
        ActivityThread.getPackageManager().apps.put(WECHAT,new ApplicationInfo(11001,0));
        ActivityManager.RecentTaskInfo card=new ActivityManager.RecentTaskInfo(41,WECHAT,true);
        am.recent.add(card);
        card.topActivity=new ComponentName(WECHAT,"com.tencent.mm.ui.LauncherUI");
        check(!MiniPrograms.inBackground(os.tasks().get(WECHAT)),"visible on primary display");
        card.displayId=10049;
        check(MiniPrograms.inBackground(os.tasks().get(WECHAT)),"parked launcher");
        card.topActivity=new ComponentName(WECHAT,"com.tencent.mm.plugin.appbrand.ui.AppBrandUI");
        check(!MiniPrograms.inBackground(os.tasks().get(WECHAT)),"parked mini program");
        card.topActivity=new ComponentName("org.other","com.tencent.mm.ui.LauncherUI");
        check(!MiniPrograms.inBackground(os.tasks().get(WECHAT)),"foreign foreground activity");
        card.topActivity=new ComponentName(WECHAT,"com.tencent.mm.ui.LauncherUI");
        am.recent.add(new ActivityManager.RecentTaskInfo(42,WECHAT,false));
        check(!MiniPrograms.inBackground(os.tasks().get(WECHAT)),"second WeChat card");
        am.recent.clear();
        check(!MiniPrograms.inBackground(os.tasks().get(WECHAT)),"card gone");
        ActivityManager.RunningAppProcessInfo p=new ActivityManager.RunningAppProcessInfo(55,11001);
        for(int state=0;state<=20;state++) {
            p.processState=state;
            check(os.serviceOnly(p)==(state==3 || state==10 || state==19),"process state "+state);
        }
        p.processState=3;
        p.isFocused=true;
        check(!os.serviceOnly(p),"focused mini program");
        p.isFocused=false;
        p.flags=4;
        check(!os.serviceOnly(p),"mini program has activity");
        ActivityManager.RunningServiceInfo s=new ActivityManager.RunningServiceInfo();
        am.services.add(s);
        s.uid=11001;
        check(!os.foregroundService(11001),"regular service");
        s.foreground=true;
        check(os.foregroundService(11001),"WeChat foreground service");
        check(!os.foregroundService(11002),"unrelated UID");
    }

    public static void main(String[] args) throws Exception {
        eligibility();
        names();
        threshold();
        busy();
        interruption();
        processIdentity();
        System.out.println("QuietTasks mini-program checks passed, " + assertions + " assertions");
    }
}
