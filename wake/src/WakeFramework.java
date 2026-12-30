package dev.forstnova.quiet;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.ComponentInfo;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.SystemClock;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import dev.forstnova.quiet.WakePolicy.Kind;

/** PKX110_17.0.0.104. Resolve the entire contract before installing any callback. */
final class WakeFramework {
    private static final String AM = "com.android.server.am.";
    final Method service, provider, broadcast;
    private final Field ams, processList, procLock, serviceInfo, providerInfo;
    private final Field sender, senderUid, senderState, realUid, broadcastIntent, senderApp, enqueued;
    private final Field holdReason, holdPid;
    private final Method uidRecord, current, applied, foregroundService, allowListed;
    private final Method count, processAt, visible, lastInvisible;
    private final Method procCurrent, procApplied, procPid, adjType, adjSource, forcing;
    private final Method foregroundActivity, topUi, overlayUi;
    private final Method pm, packageState, appId, shared, system, updated;

    WakeFramework(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> manager = loader.loadClass(AM + "OplusAppStartupManager");
        Class<?> process = loader.loadClass(AM + "ProcessRecord");
        Class<?> svc = loader.loadClass(AM + "ServiceRecord");
        Class<?> cpr = loader.loadClass(AM + "ContentProviderRecord");
        Class<?> br = loader.loadClass(AM + "BroadcastRecord");
        service = decision(manager, "shouldPreventStartService", svc, int.class, int.class,
                process, String.class, Intent.class, String.class);
        provider = decision(manager, "shouldPreventStartProvider", process, cpr,
                ApplicationInfo.class, String.class, int.class);
        broadcast = decision(manager, "shouldPreventSendReceiver", loader.loadClass(AM + "BroadcastQueue"),
                br, ResolveInfo.class, loader.loadClass(AM + "BroadcastFilter"), String.class);

        serviceInfo = field(svc, "serviceInfo", ServiceInfo.class);
        providerInfo = field(cpr, "mProviderInfo", ProviderInfo.class);
        sender = field(br, "callerPackage", String.class);
        senderUid = field(br, "callingUid", int.class);
        realUid = field(br, "realCallingUid", int.class);
        senderState = field(br, "callerProcState", int.class);
        senderApp = field(br, "callerApp", process);
        enqueued = field(br, "enqueueRealTime", long.class);
        broadcastIntent = field(br, "intent", Intent.class);

        Class<?> activity = loader.loadClass(AM + "ActivityManagerService");
        Class<?> processes = loader.loadClass(AM + "ProcessList");
        ams = field(manager, "mAms", activity);
        procLock = field(activity, "mProcLock", loader.loadClass(AM + "ActivityManagerGlobalLock"));
        processList = field(activity, "mProcessList", processes);
        uidRecord = method(processes, "getUidRecordLOSP", loader.loadClass(AM + "UidRecord"), int.class);
        Class<?> uid = loader.loadClass(AM + "psc.UidRecordInternal");
        current = method(uid, "getCurProcState", int.class);
        applied = method(uid, "getSetProcState", int.class);
        foregroundService = method(uid, "getHasForegroundServices", boolean.class);
        allowListed = method(uid, "isCurAllowListed", boolean.class);
        Class<?> proc = loader.loadClass(AM + "psc.ProcessRecordInternal");
        count = method(uid, "getNumOfProcs", int.class);
        processAt = method(uid, "getProcessRecordByIndex", proc, int.class);
        visible = method(proc, "getHasVisibleActivities", boolean.class);
        lastInvisible = method(proc, "getLastInvisibleTime", long.class);
        procCurrent = method(proc, "getCurProcState", int.class);
        procApplied = method(proc, "getSetProcState", int.class);
        procPid = method(proc, "getPid", int.class);
        adjType = method(proc, "getAdjType", String.class);
        adjSource = method(proc, "getAdjSource", Object.class);
        forcing = method(proc, "getForcingToImportant", Object.class);
        foregroundActivity = method(proc, "getHasForegroundActivities", boolean.class);
        topUi = method(proc, "getHasTopUi", boolean.class);
        overlayUi = method(proc, "getHasOverlayUi", boolean.class);
        Class<?> token = loader.loadClass(AM + "ActivityManagerService$ImportanceToken");
        holdReason = field(token, "reason", String.class);
        holdPid = field(token, "pid", int.class);

        Class<?> packages = loader.loadClass("android.content.pm.PackageManagerInternal");
        Class<?> state = loader.loadClass("com.android.server.pm.pkg.PackageState");
        pm = method(activity, "getPackageManagerInternal", packages);
        packageState = method(packages, "getPackageStateInternal",
                loader.loadClass("com.android.server.pm.pkg.PackageStateInternal"), String.class);
        appId = method(state, "getAppId", int.class);
        shared = method(state, "hasSharedUser", boolean.class);
        system = method(state, "isSystem", boolean.class);
        updated = method(state, "isUpdatedSystemApp", boolean.class);
    }

    private static Field field(Class<?> owner, String name, Class<?> type) throws NoSuchFieldException {
        Field f = owner.getDeclaredField(name);
        if (f.getType() != type) throw new NoSuchFieldException("Unexpected type for " + f);
        f.setAccessible(true);
        return f;
    }

    private static Method method(Class<?> owner, String name, Class<?> result, Class<?>... args)
            throws NoSuchMethodException {
        Method m = owner.getDeclaredMethod(name, args);
        if (m.getReturnType() != result) throw new NoSuchMethodException("Unexpected result for " + m);
        m.setAccessible(true);
        return m;
    }

    private static Method decision(Class<?> owner, String name, Class<?>... args)
            throws NoSuchMethodException {
        return method(owner, name, boolean.class, args);
    }

    // Package snapshots are local to system_server. Do not call PackageManager over Binder in AMS.
    private boolean matches(Object packages, String name, int uid, boolean expectSystem)
            throws ReflectiveOperationException {
        Object state = packageState.invoke(packages, name);
        // An uninstall can race with the request. Only positive, independent identities qualify.
        return state != null && (int) appId.invoke(state) == uid && !(boolean) shared.invoke(state)
                && ((boolean) system.invoke(state) || (boolean) updated.invoke(state)) == expectSystem;
    }

    // ColorOS assigns state 8 for force-imp. A token may remain attached while the
    // process is important for another reason, so verify the active adjustment too.
    private boolean quietHold(Object proc) throws ReflectiveOperationException {
        Object token = forcing.invoke(proc);
        return holdReason.getDeclaringClass().isInstance(token)
                && ProcessHold.REASON.equals(holdReason.get(token))
                && holdPid.getInt(token) == (int) procPid.invoke(proc)
                && "force-imp".equals(adjType.invoke(proc)) && adjSource.invoke(proc) == token;
    }

    private boolean coldFromBackground(Object activity, int from, int to,
                                       Object heldSender, long requestedAt)
            throws ReflectiveOperationException {
        Object processes = processList.get(activity);
        synchronized (procLock.get(activity)) {
            // A live, cached or frozen sibling is enough to exempt the entire target UID.
            if (uidRecord.invoke(processes, to) != null) return false;
            Object caller = uidRecord.invoke(processes, from);
            if (caller == null || (boolean) foregroundService.invoke(caller)
                    || (boolean) allowListed.invoke(caller))
                return false;
            int cur = (int) current.invoke(caller), set = (int) applied.invoke(caller);
            boolean raised = cur == WakePolicy.TRANSIENT_BACKGROUND && set == cur;
            if (!raised && (heldSender != null || !WakePolicy.background(cur)
                    || !WakePolicy.background(set))) return false;
            // A freshly started background job is not a user handoff. Check the actual UI history
            // of every process in the caller UID, including siblings of the requesting service.
            int n = (int) count.invoke(caller);
            boolean confirmed = false;
            for (int i = 0; i < n; i++) {
                Object p = processAt.invoke(caller, i);
                if ((boolean) visible.invoke(p)
                        || WakePolicy.recentlyVisible(requestedAt, (long) lastInvisible.invoke(p)))
                    return false;
                if (raised) {
                    if ((boolean) foregroundActivity.invoke(p) || (boolean) topUi.invoke(p)
                            || (boolean) overlayUi.invoke(p)) return false;
                    int state = (int) procCurrent.invoke(p), committed = (int) procApplied.invoke(p);
                    if (state == WakePolicy.TRANSIENT_BACKGROUND && committed == state) {
                        // A single genuine transient sibling vetoes the entire UID.
                        if (!quietHold(p)) return false;
                        if (heldSender == null || heldSender == p) confirmed = true;
                    } else if (!WakePolicy.background(state) || !WakePolicy.background(committed)) {
                        return false;
                    }
                }
            }
            return raised ? confirmed : n > 0;
        }
    }

    /** Only a positive decision carries a log line. No URI, extra, action or notification payload. */
    String blockedRoute(Object manager, Method entry, Object[] args) throws ReflectiveOperationException {
        Kind kind;
        String from;
        int uid;
        ComponentInfo target;
        Intent intent;
        Object heldSender = null;
        long requestedAt = SystemClock.elapsedRealtime();
        if (service.equals(entry)) {
            // The separate actionBlk probe has no resolved ServiceRecord.
            if ("bindService".equals(args[6])) kind = Kind.BIND;
            else if ("startService".equals(args[6])) kind = Kind.START;
            else return null;
            uid = (int) args[2];
            from = (String) args[4];
            target = (ServiceInfo) serviceInfo.get(args[0]);
            intent = (Intent) args[5];
        } else if (provider.equals(entry)) {
            kind = Kind.PROVIDER;
            uid = (int) args[4];
            from = (String) args[3];
            ProviderInfo info = (ProviderInfo) providerInfo.get(args[1]);
            // Preserve share sheets, file pickers and document grants even after the UI is gone.
            if (info.grantUriPermissions || "android.permission.MANAGE_DOCUMENTS".equals(info.readPermission)
                    || info.applicationInfo.uid != ((ApplicationInfo) args[2]).uid) return null;
            target = info;
            intent = null;
        } else if (broadcast.equals(entry)) {
            // Only the static cold receiver path. Never alter warm, special or dynamic delivery.
            if (!"startProcess".equals(args[4])) return null;
            kind = Kind.BROADCAST;
            Object record = args[1];
            uid = senderUid.getInt(record);
            if (realUid.getInt(record) != uid) return null;
            int sentState = senderState.getInt(record);
            if (sentState == WakePolicy.TRANSIENT_BACKGROUND) {
                heldSender = senderApp.get(record);
                if (heldSender == null) return null;
            } else if (!WakePolicy.background(sentState)) return null;
            // The queue uses elapsedRealtime. Keep the handoff window tied to enqueue
            // even if delivery is delayed until after the 30 seconds have passed.
            requestedAt = enqueued.getLong(record);
            if (requestedAt <= 0) return null;
            from = (String) sender.get(record);
            target = ((ResolveInfo) args[2]).activityInfo;
            intent = (Intent) broadcastIntent.get(record);
        } else {
            throw new IllegalArgumentException("Unexpected QuietWake method " + entry);
        }
        int toUid = target.applicationInfo.uid;
        if (from == null || !WakePolicy.appPair(uid, toUid) || !target.exported) return null;
        if (intent != null && (intent.getData() != null || intent.getClipData() != null
                || (intent.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_RECEIVER_FOREGROUND)) != 0))
            return null;
        String to = target.packageName;
        if (!WakePolicy.candidate(from, to, target.name, intent == null ? null : intent.getAction()))
            return null;
        Object activity = ams.get(manager);
        if (!coldFromBackground(activity, uid, toUid, heldSender, requestedAt)) return null;
        Object packages = pm.invoke(activity);
        boolean cleanup = WakePolicy.phoneCleanup(kind, from, to, target.name);
        if (!matches(packages, from, uid, cleanup) || !matches(packages, to, toUid, false))
            return null;
        return kind + " " + from + " -> " + to + "/" + target.name;
    }
}
