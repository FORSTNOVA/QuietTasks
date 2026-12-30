package dev.forstnova.quietprobe;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

public final class PushService extends Service {
    private static final String CHANNEL = "quietprobe";
    private static final int NOTICE = 501;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private int beats;
    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            log("beat=" + ++beats);
            timer.postDelayed(this, 2000);
        }
    };

    private static void log(String event) {
        Log.i("QuietProbe", "push pid=" + Process.myPid() + " t=" + SystemClock.elapsedRealtime()
                + " " + event);
    }

    @Override public void onCreate() {
        super.onCreate();
        log("create");
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (!nm.areNotificationsEnabled()) {
            throw new IllegalStateException("QuietProbe requires POST_NOTIFICATIONS for this test");
        }
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "推送测试",
                NotificationManager.IMPORTANCE_LOW));
        nm.notify(NOTICE, new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("QuietProbe 推送测试")
                .setContentText("独立推送进程 PID " + Process.myPid())
                .setOngoing(true)
                .build());
        timer.post(heartbeat);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        log("start id=" + startId);
        return START_NOT_STICKY;
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        log("taskRemoved");
        super.onTaskRemoved(rootIntent);
    }

    @Override public void onDestroy() {
        timer.removeCallbacks(heartbeat);
        getSystemService(NotificationManager.class).cancel(NOTICE);
        log("destroy");
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null; // Started service only, no binding interface.
    }
}
