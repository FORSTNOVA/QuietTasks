package dev.forstnova.quietprobe;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.widget.TextView;

public final class MainActivity extends Activity {
    private final Handler timer = new Handler(Looper.getMainLooper());
    private TextView status;
    private AudioTrack track;
    private MediaSession mediaSession;
    private int beats;
    private String state;

    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            ActivityManager am = getSystemService(ActivityManager.class);
            int count = 0;
            StringBuilder processes = new StringBuilder();
            for (ActivityManager.RunningAppProcessInfo p : am.getRunningAppProcesses()) {
                if (p.uid == Process.myUid()) {
                    count++;
                    processes.append(p.processName.endsWith(":push") ? "推送" : "主进程")
                            .append("  PID ").append(p.pid).append('\n');
                }
            }
            beats++;
            status.setText("QuietProbe\n\n进程数 " + count + "\n" + processes
                    + "\n主进程心跳 " + beats + "\n音频会话 " + track.getAudioSessionId()
                    + "\nMediaSession " + (mediaSession == null ? "关闭" : "播放中")
                    + "\n\n每 2 秒播放一次轻音");
            log("beat=" + beats + " state=" + state + " processes=" + count
                    + " session=" + track.getAudioSessionId()
                    + " mediaSession=" + (mediaSession != null)
                    + " head=" + track.getPlaybackHeadPosition());
            timer.postDelayed(this, 2000);
        }
    };

    private static void log(String event) {
        Log.i("QuietProbe", "main pid=" + Process.myPid() + " t=" + SystemClock.elapsedRealtime()
                + " " + event);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        log("create");
        status = new TextView(this);
        status.setTextSize(20);
        status.setGravity(Gravity.CENTER);
        setContentView(status);
        if (startService(new Intent(this, PushService.class)) == null) {
            throw new IllegalStateException("QuietProbe could not start PushService");
        }
        track = createTone();
        track.play();
        // Keep both runs acoustically identical. Neither requests audio focus.
        if (getIntent().getBooleanExtra("media_session", false)) {
            mediaSession = new MediaSession(this, "QuietProbe");
            mediaSession.setPlaybackToLocal(track.getAudioAttributes());
            mediaSession.setPlaybackState(new PlaybackState.Builder()
                    .setState(PlaybackState.STATE_PLAYING, 0, 1f)
                    .build());
            mediaSession.setActive(true);
        }
        timer.post(heartbeat);
    }

    private static AudioTrack createTone() {
        // 100 ms at about -60 dBFS, with a fade at both ends. Loop in AudioTrack
        // so the audio clock and the app's main-thread heartbeat are independent.
        int rate = 16000;
        short[] samples = new short[rate * 2];
        int tone = rate / 10;
        for (int i = 0; i < tone; i++) {
            double envelope = Math.sin(Math.PI * i / tone);
            samples[i] = (short) Math.round(32 * envelope * envelope
                    * Math.sin(2 * Math.PI * 440 * i / rate));
        }
        AudioTrack player = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setSampleRate(rate).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(samples.length * 2)
                .build();
        int written = player.write(samples, 0, samples.length);
        if (written != samples.length) {
            player.release();
            throw new IllegalStateException("AudioTrack.write returned " + written);
        }
        int loop = player.setLoopPoints(0, samples.length, -1);
        if (loop != AudioTrack.SUCCESS) {
            player.release();
            throw new IllegalStateException("AudioTrack.setLoopPoints returned " + loop);
        }
        return player;
    }

    @Override protected void onResume() {
        super.onResume();
        state = "resumed";
        log(state);
    }

    @Override protected void onPause() {
        state = "paused";
        log(state);
        super.onPause();
    }

    @Override protected void onStop() {
        state = "stopped";
        log(state);
        super.onStop();
    }

    @Override protected void onDestroy() {
        timer.removeCallbacks(heartbeat);
        if (mediaSession != null) {
            mediaSession.setActive(false);
            mediaSession.release();
        }
        track.release();
        log("destroy");
        super.onDestroy();
    }
}
