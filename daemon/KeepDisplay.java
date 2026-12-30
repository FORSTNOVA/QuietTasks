package dev.forstnova.quiet;

import android.content.ComponentName;
import android.graphics.Point;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** ColorOS APP_KEEP displays, accessed only by the daemon's serial worker. */
final class KeepDisplay {
    private static final int VIRTUAL = 5;
    private static final int MAX_DISPLAYS = 3;
    private static final int APP_KEEP_MODE = 7;
    private static final int BACKGROUND_FPS = 5;
    private static final String VRR_PREFIX = "QuietTasks:";
    private final Object displays, tasks, mirage, taskService;
    private final Method getDisplay, getDisplayIds, getTasks, move, release, focusTask, castMode;
    private final Path dir;
    private final String boot;
    private final Map<Integer, Lease> parked = new HashMap<>();
    private final Set<Integer> knownDisplays = new HashSet<>();

    /** The user switched back or the task disappeared before the handoff. */
    static final class Cancelled extends Exception {
        Cancelled(String message) { super(message); }
    }

    /** Per-app failure. No outstanding display or cap belongs to this request. */
    static final class ParkRejected extends Exception {
        ParkRejected(String message) { super(message); }
        private ParkRejected(Denied cause) { super(cause.getMessage(), cause); }
    }

    // Service denials during restore remain fatal. Only a completed park rollback
    // can translate a denial into a per-app rejection.
    private static final class Denied extends IllegalStateException {
        Denied(String message) { super(message); }
    }

    KeepDisplay(File stateDir) throws Exception {
        Class<?> dm = Class.forName("android.hardware.display.DisplayManagerGlobal");
        displays = dm.getMethod("getInstance").invoke(null);
        getDisplay = dm.getMethod("getDisplayInfo", int.class);
        getDisplayIds = dm.getMethod("getDisplayIds", boolean.class);
        Class<?> atm = Class.forName("android.app.ActivityTaskManager");
        tasks = atm.getMethod("getInstance").invoke(null);
        getTasks = atm.getMethod("getTasks", int.class);
        Class<?> mm = Class.forName("com.oplus.miragewindow.OplusMirageWindowManager");
        mirage = mm.getMethod("getInstance").invoke(null);
        castMode = mm.getMethod("getMirageDisplayCastMode", int.class);
        move = mm.getMethod("moveTaskToDisplay", int.class, int.class, boolean.class);
        release = mm.getMethod("releaseVirtualDisplayDevice", int.class);
        taskService = atm.getMethod("getService").invoke(null);
        focusTask = Class.forName("android.app.IActivityTaskManager").getMethod("setFocusedTask", int.class);
        dir = Files.createDirectories(stateDir.toPath().resolve("keep-displays"));
        boot = new String(Files.readAllBytes(new File("/proc/sys/kernel/random/boot_id").toPath()),
                StandardCharsets.US_ASCII).trim();
        recover();
    }

    private static int number(Object o, String field) throws ReflectiveOperationException {
        return o.getClass().getField(field).getInt(o);
    }

    private List<?> running() throws ReflectiveOperationException {
        return (List<?>) getTasks.invoke(tasks, Integer.MAX_VALUE);
    }

    private int[] displayIds() throws ReflectiveOperationException {
        return (int[]) getDisplayIds.invoke(displays, true);
    }

    boolean hasCapacity() throws ReflectiveOperationException {
        return hasCapacity(displayIds());
    }

    // The ROM counts mode 7 displays across all callers. A display can disappear
    // between enumeration and getDisplayInfo; keep counting our leases until restored.
    private boolean hasCapacity(int[] ids) throws ReflectiveOperationException {
        Set<Integer> occupied = new HashSet<>();
        for (Lease lease : parked.values()) occupied.add(lease.display);
        for (int id : ids) {
            if (id == 0 || occupied.contains(id)) continue;
            Object info = getDisplay.invoke(displays, id);
            if (info == null || number(info, "type") != VIRTUAL) continue;
            String unique = (String) info.getClass().getField("uniqueId").get(info);
            String name = (String) info.getClass().getField("name").get(info);
            if ((unique != null && unique.startsWith("oplus_mirage_keep_alive"))
                    || (name != null && name.startsWith("Mirage_keepalive_display"))) occupied.add(id);
        }
        // DisplayManager removes a display before the vendor session retires.
        // A retired ID still in mode 7 counts toward the global limit.
        for (int id : knownDisplays) {
            if (!occupied.contains(id) && (int)castMode.invoke(mirage, id)==APP_KEEP_MODE)
                occupied.add(id);
        }
        knownDisplays.clear();
        knownDisplays.addAll(occupied);
        return occupied.size() < MAX_DISPLAYS;
    }

    private Bundle options() throws ReflectiveOperationException {
        Object screen = getDisplay.invoke(displays, 0);
        int w = number(screen, "logicalWidth"), h = number(screen, "logicalHeight");
        Class<?> c = Class.forName("com.oplus.miragewindow.OplusMirageOptions");
        Object o = c.getMethod("makeAppKeepModeOptions").invoke(null);
        c.getMethod("setDensityDpi", int.class).invoke(o, number(screen, "logicalDensityDpi"));
        c.getMethod("setXDpi", float.class).invoke(o, screen.getClass().getField("physicalXDpi").getFloat(screen));
        c.getMethod("setYDpi", float.class).invoke(o, screen.getClass().getField("physicalYDpi").getFloat(screen));
        c.getMethod("setDisplayHeight", int.class).invoke(o, Math.min(w, h));
        c.getMethod("setDisplayWidth", int.class).invoke(o, Math.max(w, h));
        c.getMethod("setRefreshRate", int.class).invoke(o, BACKGROUND_FPS);
        return (Bundle) c.getMethod("toBundle").invoke(o);
    }

    // Same per-package contract as ColorOS GameBackToVirtualDisplayModule.
    // A shared description lets the next request overwrite the first game's cap.
    // The per-package key is also stable across same-boot recovery.
    private static void frameRate(String pkg, boolean reset) throws ReflectiveOperationException {
        Object binder = Class.forName("android.os.ServiceManager").getMethod("getService", String.class)
                .invoke(null, "oplus_vrr_service");
        if (binder == null) throw new IllegalStateException("oplus_vrr_service unavailable for " + pkg);
        Class<?> service = Class.forName("com.oplus.vrr.IOPlusRefreshRate");
        Object vrr = Class.forName("com.oplus.vrr.IOPlusRefreshRate$Stub")
                .getMethod("asInterface", IBinder.class).invoke(null, binder);
        float fps = reset ? 0f : BACKGROUND_FPS;
        boolean accepted = (boolean) service.getMethod("setFrameRateTargetControl",
                float.class, String.class, boolean.class, String.class)
                .invoke(vrr, fps, pkg, reset, VRR_PREFIX + pkg);
        if (!accepted)
            throw new Denied("VRR rejected package=" + pkg + " fps=" + fps + " reset=" + reset);
        System.out.println("VRR package=" + pkg + " fps=" + fps + " reset=" + reset);
    }

    private static String identity(Object info) throws ReflectiveOperationException {
        String unique = (String) info.getClass().getField("uniqueId").get(info);
        if (number(info, "type") != VIRTUAL || unique == null || unique.isEmpty())
            throw new IllegalStateException("Not an identifiable virtual display: " + info);
        return unique;
    }

    // DisplayManager publishes the ID before WindowManager attaches DisplayContent.
    // Oplus silently discards a move sent during that interval.
    private static void awaitWindowManager(int id) throws ReflectiveOperationException {
        Object binder = Class.forName("android.os.ServiceManager").getMethod("getService", String.class)
                .invoke(null, "window");
        Object wm = Class.forName("android.view.IWindowManager$Stub")
                .getMethod("asInterface", IBinder.class).invoke(null, binder);
        Method size = Class.forName("android.view.IWindowManager")
                .getMethod("getBaseDisplaySize", int.class, Point.class);
        Point bounds = new Point();
        long until = SystemClock.elapsedRealtime() + 3000;
        do {
            size.invoke(wm, id, bounds);
            if (bounds.x > 0 && bounds.y > 0) return;
            SystemClock.sleep(30);
        } while (SystemClock.elapsedRealtime() < until);
        throw new Denied("WindowManager has no bounds for display " + id);
    }

    private static final class Lease {
        final int task, display;
        final String pkg, unique;
        boolean capped;
        long releaseAt;
        int retries;

        Lease(int task, String pkg, int display, String unique) {
            this.task = task;
            this.pkg = pkg;
            this.display = display;
            this.unique = unique;
        }
    }

    private Path receipt(int task) {
        return dir.resolve("task-" + task + ".lease");
    }

    private void recover() throws Exception {
        Exception failure = null;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "task-*.lease")) {
            for (Path file : files) {
                // A rejected VRR reset must not strand the other games off-screen.
                try {
                    recover(file);
                } catch (Exception error) {
                    if (failure == null) failure = new Exception("APP_KEEP recovery failed");
                    failure.addSuppressed(new IOException("Cannot recover " + file, error));
                }
            }
        }
        if (failure != null) throw failure;
    }

    private void recover(Path file) throws Exception {
        List<String> fields = Files.readAllLines(file, StandardCharsets.UTF_8);
        if (fields.size() != 5) throw new IOException("Invalid display receipt: " + file);
        Lease lease = new Lease(Integer.parseInt(fields.get(1)), fields.get(2),
                Integer.parseInt(fields.get(3)), fields.get(4));
        if (lease.task <= 0 || lease.display <= 0 || !file.equals(receipt(lease.task)))
            throw new IOException("Invalid task or display in " + file);
        // Display IDs are local to a boot. Never touch a reused ID after reboot.
        if (!boot.equals(fields.get(0))) {
            Files.delete(file);
        } else {
            lease.capped = true;
            parked.put(lease.task, lease);
            restore(lease.task, lease.pkg, false);
        }
    }

    // A dead task may still have a realActivity in recents. Only live activities
    // can be moved or focused; an empty shell must not be relaunched.
    private static boolean live(Object t) throws ReflectiveOperationException {
        return t.getClass().getField("baseActivity").get(t) != null;
    }

    private static Object find(List<?> list, int task, String pkg) throws ReflectiveOperationException {
        for (Object t : list) {
            if (number(t, "taskId") == task && live(t)) {
                ComponentName owner = (ComponentName) t.getClass().getField("realActivity").get(t);
                if (number(t, "userId") != 0 || owner == null || !pkg.equals(owner.getPackageName()))
                    throw new IllegalStateException("Wrong owner for task " + task + ": " + owner);
                return t;
            }
        }
        return null;
    }

    private int location(int task, String pkg) throws ReflectiveOperationException {
        Object t = find(running(), task, pkg);
        return t == null ? -1 : number(t, "displayId");
    }

    private static boolean background(Object t) throws ReflectiveOperationException {
        return !t.getClass().getField("isVisible").getBoolean(t)
                && !t.getClass().getField("isFocused").getBoolean(t)
                && !t.getClass().getField("isSleeping").getBoolean(t);
    }

    private void requireBackground(int task, String pkg) throws ReflectiveOperationException, Cancelled {
        List<?> list = running();
        Object target = find(list, task, pkg);
        if (target == null) throw new Cancelled("Task disappeared: " + task);
        if (number(target, "displayId") != 0 || !background(target))
            throw new Cancelled("Task no longer in background on primary display: " + task);
        // A second task can open during display creation. VRR would also cap that task.
        for (Object t : list) {
            if (t == target || number(t, "userId") != 0 || !live(t)) continue;
            ComponentName owner = (ComponentName) t.getClass().getField("realActivity").get(t);
            if (owner != null && pkg.equals(owner.getPackageName()))
                throw new Cancelled("Multiple live tasks for " + pkg);
        }
    }

    private int transfer(Lease lease, int target) throws ReflectiveOperationException, Cancelled {
        move.invoke(mirage, lease.task, target, target != 0);
        long until = SystemClock.elapsedRealtime() + 4000;
        int actual;
        do {
            Object t = find(running(), lease.task, lease.pkg);
            actual = t == null ? -1 : number(t, "displayId");
            if (actual == target || actual == -1) return actual;
            if (target != 0 && actual == 0 && !background(t))
                throw new Cancelled("Task returned to foreground during transfer: " + lease.task);
            SystemClock.sleep(60);
        } while (SystemClock.elapsedRealtime() < until);
        throw new Denied("Task " + lease.task + " on display " + actual + ", expected " + target);
    }

    // A successful onTop move can redirect the next unqualified launch to APP_KEEP.
    // Re-focus only the visible primary task, never one from the previous snapshot.
    private void focusPrimary(int parkedTask) throws ReflectiveOperationException {
        List<?> list = running();
        if (list.isEmpty() || number(list.get(0), "taskId") != parkedTask) return;
        for (Object t : list) {
            if (number(t, "displayId") == 0 && number(t, "userId") == 0 && live(t)
                    && t.getClass().getField("isVisible").getBoolean(t)
                    && !t.getClass().getField("isSleeping").getBoolean(t)) {
                int primary = number(t, "taskId");
                focusTask.invoke(taskService, primary);
                System.out.println("FOCUS primary task=" + primary);
                return;
            }
        }
        System.out.println("FOCUS no awake visible primary task while parking task=" + parkedTask);
    }

    private boolean tryReleaseEmpty(int id) throws ReflectiveOperationException {
        for (Object t : running()) {
            if (number(t, "displayId") == id && live(t)) return false;
        }
        release.invoke(mirage, id);
        long until = SystemClock.elapsedRealtime() + 4000;
        while (getDisplay.invoke(displays, id) != null || Arrays.stream(displayIds()).anyMatch(d -> d == id)) {
            if (SystemClock.elapsedRealtime() >= until)
                throw new IllegalStateException("Display release timed out: " + id);
            SystemClock.sleep(60);
        }
        return true;
    }

    private void releaseEmpty(int id) throws ReflectiveOperationException {
        if (!tryReleaseEmpty(id)) throw new IllegalStateException("New display " + id + " is occupied");
    }

    // Since 0.4.3 a second activity may still be on APP_KEEP after its main task returned.
    // Keep the receipt and slot until this specific display is empty and confirmed released.
    boolean deferPark(int task, String pkg) {
        for (Lease lease : parked.values())
            if (lease.releaseAt != 0 && (lease.task == task || lease.pkg.equals(pkg))) return true;
        return false;
    }

    private boolean drain(Lease lease) throws ReflectiveOperationException, Cancelled {
        if (!ownedDisplay(lease)) return true;
        int candidate = -1;
        for (Object t : running()) {
            if (number(t, "displayId") != lease.display || !live(t)) continue;
            ComponentName owner = (ComponentName) t.getClass().getField("realActivity").get(t);
            if (number(t, "userId") != 0 || owner == null || !lease.pkg.equals(owner.getPackageName()))
                return false;
            candidate = number(t, "taskId");
        }
        if (candidate > 0) {
            if (!ownedDisplay(lease) || location(candidate, lease.pkg) != lease.display) return false;
            transfer(new Lease(candidate, lease.pkg, lease.display, lease.unique), 0);
        }
        return !ownedDisplay(lease) || tryReleaseEmpty(lease.display);
    }

    void retryReleases() {
        long now = SystemClock.elapsedRealtime();
        for (Iterator<Lease> it = parked.values().iterator(); it.hasNext();) {
            Lease lease = it.next();
            if (lease.releaseAt == 0 || now < lease.releaseAt) continue;
            lease.retries++;
            int delay = lease.retries == 1 ? 5 : lease.retries == 2 ? 15 : 60;
            lease.releaseAt = now + delay * 1000L;
            try {
                if (drain(lease)) {
                    Files.delete(receipt(lease.task));
                    it.remove();
                    System.out.println("DISPLAY_CLEAN display=" + lease.display);
                } else if (lease.retries <= 3 || lease.retries % 60 == 0) {
                    System.out.println("DISPLAY_RETRY display=" + lease.display + " reason=busy delay_s=" + delay);
                }
            } catch (ReflectiveOperationException | Cancelled | IllegalStateException | IOException error) {
                System.out.println("DISPLAY_RETRY display=" + lease.display + " delay_s=" + delay);
                error.printStackTrace(System.out);
            }
        }
    }

    // If creation or transfer fails, unwind without hiding the original error.
    private final class Pending implements AutoCloseable {
        final int id;
        Lease recorded;
        boolean moving, committed;
        Pending(int id) { this.id = id; }
        public void close() throws Exception {
            if (!committed) {
                if (recorded == null) releaseEmpty(id);
                else if (moving) restore(recorded.task, recorded.pkg, false);
                else {
                    // No move was issued. Never touch a task now owned by another display.
                    if (ownedDisplay(recorded)) releaseEmpty(id);
                    forget(recorded);
                }
            }
        }
    }

    int park(int task, String pkg) throws Exception {
        if (parked.containsKey(task)) throw new IllegalStateException("Already parked: " + task);
        requireBackground(task, pkg);
        int[] before = displayIds();
        if (!hasCapacity(before)) throw new ParkRejected("APP_KEEP display limit reached");
        int id = (int) mirage.getClass().getMethod("createVirtualDisplayDevice", Bundle.class)
                .invoke(mirage, options());
        if (id <= 0) throw new ParkRejected("APP_KEEP creation refused, displayId=" + id);
        if (Arrays.stream(before).anyMatch(old -> old == id))
            throw new IllegalStateException("Existing display returned by APP_KEEP: " + id);
        knownDisplays.add(id);
        try (Pending pending = new Pending(id)) {
            long until = SystemClock.elapsedRealtime() + 3000;
            Object info = getDisplay.invoke(displays, id);
            while (info == null && SystemClock.elapsedRealtime() < until) {
                SystemClock.sleep(60);
                info = getDisplay.invoke(displays, id);
            }
            if (info == null) throw new Denied("Display not published: " + id);
            Lease lease = new Lease(task, pkg, id, identity(info));
            Files.write(receipt(task), Arrays.asList(boot, Integer.toString(task), pkg,
                    Integer.toString(id), lease.unique), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.SYNC);
            pending.recorded = lease;
            parked.put(task, lease);
            awaitWindowManager(id);
            if (!ownedDisplay(lease)) throw new Denied("Display disappeared before transfer: " + id);
            requireBackground(task, pkg);
            pending.moving = true;
            if (transfer(lease, id) == -1)
                throw new Cancelled("Task disappeared during transfer: " + task);
            frameRate(pkg, false);
            lease.capped = true;
            focusPrimary(task);
            pending.committed = true;
            return id;
        } catch (Cancelled | Denied error) {
            // try-with-resources attaches rollback failures to the original exception.
            // They must never reach the daemon as a recoverable per-app outcome.
            if (error.getSuppressed().length != 0)
                throw new IllegalStateException("APP_KEEP rollback failed for task " + task, error);
            if (error instanceof Cancelled) throw error;
            throw new ParkRejected((Denied) error);
        }
    }

    void restore(int task, String pkg, boolean focus) throws Exception {
        Lease lease = parked.get(task);
        if (lease == null || !lease.pkg.equals(pkg))
            throw new IllegalArgumentException("No matching display lease for task=" + task + " package=" + pkg);
        knownDisplays.add(lease.display);
        // Recover the task and focus first, even if VRR later rejects the release.
        // Uncap on transfer failure too. Retain the receipt until both operations succeed.
        try (AutoCloseable uncap = () -> {
            if (lease.capped) {
                frameRate(pkg, true);
                lease.capped = false;
            }
        }) {
            restoreTask(lease, focus);
        }
        if (lease.releaseAt == 0) forget(lease);
    }

    private void forget(Lease lease) throws IOException {
        Files.delete(receipt(lease.task));
        parked.remove(lease.task);
    }

    private boolean ownedDisplay(Lease lease) throws ReflectiveOperationException {
        Object info = getDisplay.invoke(displays, lease.display);
        if (info == null && Arrays.stream(displayIds()).anyMatch(id -> id == lease.display))
            throw new IllegalStateException("Display still listed without identity: " + lease.display);
        if (info != null && !lease.unique.equals(identity(info)))
            throw new IllegalStateException("Display identity changed: " + lease.display);
        return info != null;
    }

    private void restoreTask(Lease lease, boolean focus) throws Exception {
        int task = lease.task;
        String pkg = lease.pkg;
        boolean exists = ownedDisplay(lease);
        int current = location(task, pkg);
        if (current == lease.display) {
            if (!exists) throw new IllegalStateException("Missing display for live task " + task);
            current = transfer(lease, 0);
        }
        if (ownedDisplay(lease) && !tryReleaseEmpty(lease.display)) {
            lease.releaseAt = SystemClock.elapsedRealtime() + 2000;
            System.out.println("DISPLAY_DEFER task=" + task + " display=" + lease.display);
        }
        if (current > 0) throw new IllegalStateException("Task " + task + " moved elsewhere: " + current);
        if (focus && current == 0 && location(task, pkg) == 0) focusTask.invoke(taskService, task);
    }
}
