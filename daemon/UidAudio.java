package dev.forstnova.quiet;

import android.app.ActivityManager;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** PKX110 ColorOS 17, same per-process audio commands as GameBackToVirtualDisplayModule. */
final class UidAudio {
    private static final Pattern RECORD = Pattern.compile("([1-9][0-9]*)-(1[0-9]{4})[.]mute");
    private final Method setParameters;
    private final Path journal;
    private final Set<Integer> mutedUids = new HashSet<>();
    private final Map<Integer, Integer> applied = new HashMap<>();

    UidAudio(File stateDir) throws ReflectiveOperationException, IOException {
        setParameters = Class.forName("android.media.AudioSystem")
                .getMethod("setParameters", String.class);
        journal = Files.createDirectories(stateDir.toPath().resolve("audio"));
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(journal)) {
            for (Path path : entries) {
                Matcher match = RECORD.matcher(path.getFileName().toString());
                if (!match.matches()) throw new IOException("Invalid audio journal entry: " + path);
                int pid = Integer.parseInt(match.group(1));
                int uid = Integer.parseInt(match.group(2));
                clearMute(pid, uid);
                System.out.println("Recovered audio pid=" + pid + " uid=" + uid);
            }
        }
    }

    private void setMuted(int pid, int uid, boolean muted) throws ReflectiveOperationException {
        String command = "oplusMuteStream=" + (muted ? "4:" : "3:") + pid + "|" + uid;
        int status = (Integer) setParameters.invoke(null, command);
        if (status != 0) {
            throw new IllegalStateException("AudioSystem rejected " + command + ", status=" + status);
        }
        System.out.println("AudioSystem accepted " + command);
    }

    private Path record(int pid, int uid) {
        return journal.resolve(pid + "-" + uid + ".mute");
    }

    private void clearMute(int pid, int uid) throws ReflectiveOperationException, IOException {
        setMuted(pid, uid, false);
        Files.delete(record(pid, uid));
    }

    synchronized void mute(int uid) {
        mutedUids.add(uid);
    }

    synchronized void restore(int uid) throws ReflectiveOperationException, IOException {
        Iterator<Map.Entry<Integer, Integer>> it = applied.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, Integer> entry = it.next();
            if (entry.getValue() == uid) {
                clearMute(entry.getKey(), uid);
                it.remove();
            }
        }
        mutedUids.remove(uid);
    }

    synchronized void tick(List<ActivityManager.RunningAppProcessInfo> processes)
            throws ReflectiveOperationException, IOException {
        if (mutedUids.isEmpty()) return;
        Map<Integer, Integer> wanted = new HashMap<>();
        for (ActivityManager.RunningAppProcessInfo proc : processes) {
            if (mutedUids.contains(proc.uid)) wanted.put(proc.pid, proc.uid);
        }
        Iterator<Map.Entry<Integer, Integer>> it = applied.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, Integer> entry = it.next();
            if (!entry.getValue().equals(wanted.get(entry.getKey()))) {
                clearMute(entry.getKey(), entry.getValue());
                it.remove();
            }
        }
        for (Map.Entry<Integer, Integer> entry : wanted.entrySet()) {
            if (!applied.containsKey(entry.getKey())) {
                // Atomic filename records intent before the audio command, even across SIGKILL.
                Files.createFile(record(entry.getKey(), entry.getValue()));
                applied.put(entry.getKey(), entry.getValue());
                setMuted(entry.getKey(), entry.getValue(), true);
            }
        }
    }
}
