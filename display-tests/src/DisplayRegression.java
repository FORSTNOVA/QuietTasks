package dev.forstnova.quiet;

import android.os.Bundle;
import android.os.SystemClock;
import host.Device;
import host.Device.Task;
import java.io.File;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;
import static host.Device.device;

/** Run real park/restore/recover with real receipt files and simulated Binder services. */
public final class DisplayRegression {
    private static final String GAME = "app.game";
    private static final String SECOND = "app.second";
    private static final File STATE = new File("state");
    private static final Path DIR = STATE.toPath().resolve("keep-displays");
    private static KeepDisplay keep;
    private static Task home, game;
    private static int assertions, cases;
    private interface Action { void run() throws Exception; }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why + " calls=" + device.calls);
        assertions++;
    }
    private static void calls(String... expected) {
        check(device.calls.equals(Arrays.asList(expected)), "Expected " + Arrays.toString(expected));
        device.calls.clear();
    }
    private static void receipts(String... expected) throws Exception {
        Set<String> files = new HashSet<>();
        try (Stream<Path> contents = Files.list(DIR)) {
            contents.forEach(path -> files.add(path.getFileName().toString()));
        }
        check(files.equals(new HashSet<>(Arrays.asList(expected))), "Unexpected receipts " + files);
    }
    private static <T extends Exception> T reject(Class<T> type, String text, Action action) throws Exception {
        try {
            action.run();
        } catch (Exception e) {
            if (!type.isInstance(e) || !e.getMessage().contains(text)) throw e;
            assertions++;
            return type.cast(e);
        }
        throw new AssertionError("Expected " + text + " calls=" + device.calls);
    }
    private static void clean() throws Exception {
        receipts();
        check(device.screens.keySet().equals(Collections.singleton(0)), "Leaked display");
        check(device.capped.isEmpty(), "Leaked cap " + device.capped);
        for (Task t : device.tasks) check(t.baseActivity == null || t.displayId == 0, "Stranded task");
    }
    private static void test(String name, Action action) throws Exception {
        device = new Device();
        home = device.add(1, "app.home");
        game = device.add(2, GAME);
        game.isVisible = false;
        keep = new KeepDisplay(STATE);
        action.run();
        clean();
        System.out.println("PASS " + name);
        cases++;
    }
    private static void park() throws Exception {
        int id = keep.park(2, GAME);
        check(id == game.displayId && id > 0, "Incorrect display");
        check(device.capped.contains(GAME), "Package not capped");
        receipts("task-2.lease");
    }
    private static void delayedWindow() throws Exception {
        device.publicationDelay = 120;
        device.windowDelay = 270;
        long start = SystemClock.elapsedRealtime();
        park();
        check(SystemClock.elapsedRealtime() - start == 390, "Did not wait for both readiness signals");
        Bundle b = device.options;
        check(b.width == 2400 && b.height == 1080 && b.density == 420 && b.refreshRate == 5
                && b.xdpi == 441.5f && b.ydpi == 437.25f, "Wrong APP_KEEP options");
        calls("create 10", "move 2 10 true", "cap app.game", "focus 1");
        check(device.tasks.get(0) == home, "Virtual display stole primary focus");
        keep.restore(2, GAME, true);
        calls("move 2 0 false", "release 10", "focus 2", "reset app.game");
        check(device.tasks.get(0) == game, "Explicit restore must focus game");
    }
    private static void freshFocus() throws Exception {
        device.add(3, "app.sleeping").isSleeping = true;
        device.add(4, "app.work").userId = 10;
        device.add(5, "app.crashed").baseActivity = null;
        device.onPark = () -> {
            home.isVisible = false;
            device.add(6, "app.browser");
        };
        park();
        calls("create 10", "move 2 10 true", "cap app.game", "focus 6");
        keep.restore(2, GAME, false);
        calls("move 2 0 false", "release 10", "reset app.game");
    }
    private static void capRefused() throws Exception {
        device.denyCap = GAME;
        reject(KeepDisplay.ParkRejected.class, "VRR rejected package=app.game fps=5.0 reset=false",
                () -> keep.park(2, GAME));
        calls("create 10", "move 2 10 true", "cap app.game", "move 2 0 false", "release 10");
        clean();
        device.denyCap = null;
        park();
        keep.restore(2, GAME, false);
    }
    private static void resetRefused() throws Exception {
        park();
        device.calls.clear();
        device.denyReset = GAME;
        reject(IllegalStateException.class, "reset=true", () -> keep.restore(2, GAME, true));
        calls("move 2 0 false", "release 10", "focus 2", "reset app.game");
        check(device.tasks.get(0) == game && game.displayId == 0, "VRR refusal blocked restore");
        receipts("task-2.lease");
        device.denyReset = null;
        new KeepDisplay(STATE);
        calls("reset app.game");
    }
    private static void taskGone(boolean crashed) throws Exception {
        park();
        device.calls.clear();
        if (crashed) game.baseActivity = null;
        else device.tasks.remove(game);
        long start = SystemClock.elapsedRealtime();
        keep.restore(2, GAME, true);
        check(SystemClock.elapsedRealtime() == start, "Waited for missing task");
        calls("release 10", "reset app.game");
    }
    private static void recoverSeveral() throws Exception {
        park();
        Task other = device.add(3, SECOND);
        other.isVisible = false;
        keep.park(3, SECOND);
        receipts("task-2.lease", "task-3.lease");
        // Refuse whichever reset the filesystem enumerates first.
        try (DirectoryStream<Path> files = Files.newDirectoryStream(DIR, "task-*.lease")) {
            device.denyReset = Files.readAllLines(files.iterator().next()).get(2);
        }
        device.calls.clear();
        Exception e = reject(Exception.class, "APP_KEEP recovery failed", () -> new KeepDisplay(STATE));
        check(e.getSuppressed().length == 1
                && e.getSuppressed()[0].getCause().getMessage().contains("VRR rejected"), "Lost cause");
        check(game.displayId == 0 && other.displayId == 0 && device.screens.size() == 1,
                "One failed reset blocked recovery of another game");
        check(device.calls.stream().noneMatch(s -> s.startsWith("focus ")), "Recovery stole focus");
        check(device.capped.equals(Collections.singleton(device.denyReset)), "Wrong cap retained");
        receipts(device.denyReset.equals(GAME) ? "task-2.lease" : "task-3.lease");
        device.denyReset = null;
        new KeepDisplay(STATE);
    }
    private static void recycledId() throws Exception {
        park();
        device.calls.clear();
        device.screens.get(10).uniqueId = "someone-else";
        reject(IllegalStateException.class, "Display identity changed", () -> keep.restore(2, GAME, true));
        calls("reset app.game");
        receipts("task-2.lease");
        device.screens.get(10).uniqueId = "oplus_mirage_keep_alive:10";
        keep.restore(2, GAME, false);
    }
    private static void reboot() throws Exception {
        park();
        Files.write(Paths.get("boot_id"), Collections.singletonList("boot-two"));
        device = new Device();
        device.screens.put(10, new Device.Display(10, 0, 0));
        Task unrelated = device.add(2, "app.unrelated");
        unrelated.displayId = 10;
        new KeepDisplay(STATE);
        calls();
        check(device.screens.containsKey(10) && unrelated.displayId == 10, "Reused ID touched after reboot");
        device = new Device();
    }

    private static void capacity() throws Exception {
        Device.Display byId = new Device.Display(6, 0, 0);
        byId.name = "other";
        Device.Display byName = new Device.Display(7, 0, 0);
        byName.uniqueId = "virtual:vendor";
        Device.Display unrelated = new Device.Display(8, 0, 0);
        unrelated.castMode = -1;
        unrelated.uniqueId = "virtual:cast";
        unrelated.name = "Mirage_cast_display";
        device.screens.put(6, byId);
        device.screens.put(8, unrelated);
        park();
        check(keep.hasCapacity(), "Double-counted own display or counted unrelated screen");
        device.screens.put(7, byName);
        check(!keep.hasCapacity(), "Missed a vendor screen or an external APP_KEEP slot");
        device.add(3, SECOND).isVisible = false;
        device.calls.clear();
        reject(KeepDisplay.ParkRejected.class, "display limit", () -> keep.park(3, SECOND));
        calls();
        check(device.capped.equals(Collections.singleton(GAME)), "Full display set affected earlier game");
        keep.restore(2, GAME, false);
        check(keep.hasCapacity(), "Restored slot still counted");
        check(device.screens.get(6) == byId && device.screens.get(7) == byName
                && device.screens.get(8) == unrelated, "Foreign display was touched");
        device.screens.keySet().removeAll(Arrays.asList(6, 7, 8));
    }

    private static void waitForSlot() throws Exception {
        check(!keep.hasCapacity(), "Unpublished mode 7 display was mistaken for a free slot");
        SystemClock.sleep(499);
        check(!keep.hasCapacity(), "Slot returned before vendor retirement");
        reject(KeepDisplay.ParkRejected.class, "display limit", () -> keep.park(2, GAME));
        calls(); // Do not even try to create while the vendor still reports mode 7.
        SystemClock.sleep(1);
        check(keep.hasCapacity(), "Mode -1 did not unblock the next app");
        park();
        check(!keep.hasCapacity(), "Prematurely freed the other two slots");
        keep.restore(2, GAME, false);
    }

    private static void externalRetirement() throws Exception {
        for (int id = 6; id <= 8; id++) device.screens.put(id, new Device.Display(id, 0, 0));
        check(!keep.hasCapacity(), "External APP_KEEP displays did not fill capacity");
        device.retirementDelay = 500;
        device.removeDisplay(6);
        device.retirementDelay = 750;
        device.removeDisplay(7);
        device.removeDisplay(8);
        device.retirementDelay = 0;
        waitForSlot();
        SystemClock.sleep(250);
        check(keep.hasCapacity(), "Expired external displays retained");
    }

    private static void ownRetirement() throws Exception {
        device.screens.put(6, new Device.Display(6, 0, 0));
        device.screens.put(7, new Device.Display(7, 0, 0));
        // No capacity scan between creation and release: the lease itself must be tracked.
        device.add(3, SECOND).isVisible = false;
        keep.park(3, SECOND);
        device.retirementDelay = 500;
        keep.restore(3, SECOND, false);
        device.retirementDelay = 0;
        calls("create 10", "move 3 10 true", "cap app.second", "focus 1",
                "move 3 0 false", "release 10", "reset app.second");
        receipts();
        waitForSlot();
        device.removeDisplay(6);
        device.removeDisplay(7);
    }

    private static void preflight() throws Exception {
        game.isVisible = true;
        reject(KeepDisplay.Cancelled.class, "no longer in background", () -> keep.park(2, GAME));
        game.isVisible = false;
        game.isFocused = true;
        reject(KeepDisplay.Cancelled.class, "no longer in background", () -> keep.park(2, GAME));
        game.isFocused = false;
        game.isSleeping = true;
        reject(KeepDisplay.Cancelled.class, "no longer in background", () -> keep.park(2, GAME));
        game.isSleeping = false;
        game.userId = 10;
        reject(IllegalStateException.class, "Wrong owner", () -> keep.park(2, GAME));
        game.userId = 0;
        reject(IllegalStateException.class, "Wrong owner", () -> keep.park(2, SECOND));
        game.baseActivity = null;
        reject(KeepDisplay.Cancelled.class, "disappeared", () -> keep.park(2, GAME));
        calls();
    }

    private static void cancelledWhileWaiting() throws Exception {
        device.windowDelay = 120;
        device.onReady = () -> game.isVisible = true;
        reject(KeepDisplay.Cancelled.class, "no longer in background", () -> keep.park(2, GAME));
        calls("create 10", "release 10");
        game.isVisible = false;
        device.onReady = () -> game.isFocused = true;
        reject(KeepDisplay.Cancelled.class, "no longer in background", () -> keep.park(2, GAME));
        calls("create 11", "release 11");
        game.isFocused = false;
        device.onReady = () -> game.displayId = 88;
        reject(KeepDisplay.Cancelled.class, "no longer in background", () -> keep.park(2, GAME));
        calls("create 12", "release 12");
        check(game.displayId == 88, "Moved task back from external screen");
        game.displayId = 0;
        device.onReady = () -> device.add(3, GAME);
        reject(KeepDisplay.Cancelled.class, "Multiple live tasks", () -> keep.park(2, GAME));
        calls("create 13", "release 13");
        device.tasks.remove(device.task(3));
        device.onReady = () -> device.tasks.remove(game);
        reject(KeepDisplay.Cancelled.class, "disappeared", () -> keep.park(2, GAME));
        calls("create 14", "release 14");
    }

    private static void failedRollback(boolean cancelled) throws Exception {
        device.ignoreRelease = true;
        if (cancelled) device.onReady = () -> game.isVisible = true;
        else device.denyCap = GAME;
        IllegalStateException error = reject(IllegalStateException.class,
                "rollback failed", () -> keep.park(2, GAME));
        Throwable reason = error.getCause();
        check(cancelled ? reason instanceof KeepDisplay.Cancelled : reason.getMessage().contains("VRR rejected"),
                "Lost original error");
        check(reason.getSuppressed().length == 1
                && reason.getSuppressed()[0].getMessage().contains("Display release timed out"),
                "Lost cleanup failure");
        receipts("task-2.lease");
        check(game.displayId == 0, "Stuck off-screen after failed cleanup");
        device.ignoreRelease = false;
        new KeepDisplay(STATE);
    }

    public static void main(String[] args) throws Exception {
        test("global capacity includes external APP_KEEP displays", DisplayRegression::capacity);
        test("external slots outlive display IDs until mode -1", DisplayRegression::externalRetirement);
        test("own slot outlives display ID and receipt until mode -1", DisplayRegression::ownRetirement);
        test("preflight cancellation and task owner checks", DisplayRegression::preflight);
        test("state changes while WindowManager attaches", DisplayRegression::cancelledWhileWaiting);
        test("display vanished before handoff", () -> {
            device.onReady = () -> device.screens.remove(10);
            reject(KeepDisplay.ParkRejected.class, "disappeared before transfer", () -> keep.park(2, GAME));
            calls("create 10");
        });
        test("identity changed before handoff", () -> {
            device.onReady = () -> device.screens.get(10).uniqueId = "foreign";
            reject(IllegalStateException.class, "Display identity changed", () -> keep.park(2, GAME));
            calls("create 10");
            receipts("task-2.lease");
            check(device.screens.get(10).uniqueId.equals("foreign"), "Touched reused screen");
            device.screens.remove(10);
            new KeepDisplay(STATE);
        });
        test("never release display containing an unrelated live activity", () -> {
            park();
            device.calls.clear();
            Task other = device.add(3, SECOND);
            other.displayId = 10;
            keep.restore(2, GAME, false);
            calls("move 2 0 false", "reset app.game");
            receipts("task-2.lease");
            check(keep.deferPark(2, SECOND) && keep.deferPark(9, GAME) && !keep.deferPark(9, SECOND),
                    "defer only the same package or task during cleanup");
            SystemClock.sleep(2000);
            keep.retryReleases();
            calls();
            check(other.displayId == 10, "never move another package's task");
            other.displayId = 0;
            SystemClock.sleep(4999);
            keep.retryReleases();
            calls();
            SystemClock.sleep(1);
            keep.retryReleases();
            calls("release 10");
            check(!keep.deferPark(2, GAME), "clear reservation after cleanup");
        });
        test("recover the game's extra task and release after the primary returns", () -> {
            park();
            device.calls.clear();
            Task other = device.add(3, GAME);
            other.displayId = 10;
            keep.restore(2, GAME, false);
            calls("move 2 0 false", "reset app.game");
            SystemClock.sleep(1999);
            keep.retryReleases();
            calls();
            SystemClock.sleep(1);
            keep.retryReleases();
            calls("move 3 0 false", "release 10");
            check(other.displayId == 0, "secondary task left behind");
        });
        test("restore a previous version's ordinary parked task on same-boot startup", () -> {
            Task ordinary = device.add(7, "com.smartvpn.client");
            ordinary.isVisible = false;
            keep.park(7, "com.smartvpn.client");
            device.calls.clear();
            new KeepDisplay(STATE);
            calls("move 7 0 false", "release 10", "reset com.smartvpn.client");
            check(ordinary.displayId == 0 && device.tasks.get(0) == home, "legacy task or wrong focus");
        });
        test("task disappears during migration", () -> {
            device.onPark = () -> device.tasks.remove(game);
            reject(KeepDisplay.Cancelled.class, "disappeared during transfer", () -> keep.park(2, GAME));
            calls("create 10", "move 2 10 true", "release 10");
        });
        test("vendor refuses creation despite available slot", () -> {
            device.refuseCreation = true;
            reject(KeepDisplay.ParkRejected.class, "creation refused", () -> keep.park(2, GAME));
            calls("create -1");
        });
        test("display publication timeout releases allocated ID", () -> {
            device.publicationDelay = 6000;
            reject(KeepDisplay.ParkRejected.class, "not published", () -> keep.park(2, GAME));
            calls("create 10", "release 10");
        });
        test("release failure during cancellation is fatal", () -> failedRollback(true));
        test("release failure during rejection is fatal", () -> failedRollback(false));
        test("asynchronous display and window attachment, manual return", DisplayRegression::delayedWindow);
        test("window timeout cleans display without attempting migration", () -> {
            device.windowDelay = 6000;
            reject(KeepDisplay.ParkRejected.class, "WindowManager has no bounds", () -> keep.park(2, GAME));
            calls("create 10", "release 10");
        });
        test("silently discarded migration is detected", () -> {
            device.ignoreMove = true;
            reject(KeepDisplay.ParkRejected.class, "on display 0, expected 10", () -> keep.park(2, GAME));
            calls("create 10", "move 2 10 true", "release 10");
        });
        test("fresh visible, awake, primary user task wins focus", DisplayRegression::freshFocus);
        test("existing primary focus is left alone", () -> {
            device.takeFocus = false;
            park();
            calls("create 10", "move 2 10 true", "cap app.game");
            game.displayId = 0;
            keep.restore(2, GAME, false);
            calls("release 10", "reset app.game");
        });
        test("no focus target while asleep", () -> {
            home.isSleeping = true;
            park();
            calls("create 10", "move 2 10 true", "cap app.game");
            keep.restore(2, GAME, false);
        });
        test("cap refusal rolls back and permits retry", DisplayRegression::capRefused);
        test("reset refusal preserves receipt after return", DisplayRegression::resetRefused);
        test("swiped task cannot be relaunched", () -> taskGone(false));
        test("dead task with recents shell cannot be relaunched", () -> taskGone(true));
        test("display release timeout is reported and retried", () -> {
            park();
            device.ignoreRelease = true;
            reject(IllegalStateException.class, "Display release timed out", () -> keep.restore(2, GAME, false));
            receipts("task-2.lease");
            check(device.capped.isEmpty(), "Release failure blocked uncap");
            device.ignoreRelease = false;
            new KeepDisplay(STATE);
        });
        test("recovery continues after individual reset failure", DisplayRegression::recoverSeveral);
        test("same-boot display identity mismatch", DisplayRegression::recycledId);
        test("reboot invalidates stale receipts", DisplayRegression::reboot);
        System.out.println("KeepDisplay passed " + cases + " cases, " + assertions + " assertions");
    }
}
