package dev.forstnova.quiet;

import android.app.ActivityManager.RunningAppProcessInfo;
import java.io.IOException;
import java.util.*;

/** The same serial worker owns recents, process holds, and the patrol. */
final class Patrol {
    private static final long INTERVAL_MS=30_000;
    private final Platform os;
    private final Protection locks, services;
    private final Map<String,Group> pending=new LinkedHashMap<>();
    private long next=INTERVAL_MS;
    private int stops;
    private String failure;

    interface Protection {
        Set<String> read() throws IOException, InterruptedException;
    }

    Patrol(Platform os,Protection locks,Protection services) {
        this.os=os;
        this.locks=locks;
        this.services=services;
    }

    private static final class Group {
        final int uid;
        final Set<Integer> pids=new TreeSet<>();
        boolean background=true;
        Group(int uid) { this.uid=uid; }
        void add(RunningAppProcessInfo p) {
            pids.add(p.pid);
            // A single visible sibling or active foreground service protects the whole package.
            background &= p.importance==RunningAppProcessInfo.IMPORTANCE_SERVICE
                    || p.importance==RunningAppProcessInfo.IMPORTANCE_CACHED;
        }
        boolean matches(Group other) {
            return other!=null && uid==other.uid && pids.equals(other.pids);
        }
        @Override public String toString() { return "uid="+uid+" pids="+pids; }
    }

    private static boolean platformComponent(String name) {
        return name.startsWith("com.coloros.") || name.startsWith("com.oplus.")
                || name.startsWith("andes.oplus.") || name.startsWith("com.heytap.")
                || name.startsWith("com.oppo.") || name.startsWith("com.oneplus.")
                || name.equals("com.topjohnwu.magisk") || name.equals("me.weishu.kernelsu")
                || name.equals("moe.shizuku.privileged.api") || name.equals("com.omarea.vtools");
    }

    private Map<String,Group> scan(Group confirm,boolean audit) throws Exception {
        // During confirmation, finish slower service queries before re-reading locks, tasks and PIDs.
        Set<String> protectedApps=new HashSet<>(PushApps.PROTECTED);
        protectedApps.add("com.smartvpn.client");
        if(confirm!=null) protectedApps.addAll(services.read());
        Set<String> locked=locks.read();
        protectedApps.addAll(locked);
        Set<Integer> protectedUids=os.mediaUids();
        Map<String,Platform.Tasks> cards=os.tasks();
        protectedApps.addAll(cards.keySet());
        for(Platform.Tasks task:cards.values()) protectedUids.add(task.uid);
        os.protectWindows(protectedApps,protectedUids);

        Map<Integer,Group> groups=new LinkedHashMap<>();
        for(RunningAppProcessInfo p:os.running()) {
            if(p.uid>=10000 && p.uid<20000 && (confirm==null || p.uid==confirm.uid))
                groups.computeIfAbsent(p.uid,Group::new).add(p);
        }
        if(!audit) groups.values().removeIf(group -> !group.background || protectedUids.contains(group.uid));
        Map<String,Group> candidates=new LinkedHashMap<>();
        Map<Integer,String> owners=os.patrolOwners(groups.keySet());
        for(Map.Entry<Integer,String> entry:owners.entrySet()) {
            String name=entry.getValue();
            Group group=groups.get(entry.getKey());
            if(group.background && !platformComponent(name) && !protectedApps.contains(name)
                    && !protectedUids.contains(group.uid)) candidates.put(name,group);
        }
        // With only locked, visible and system apps there is no reason to run any cmd process.
        if(confirm==null && !candidates.isEmpty()) candidates.keySet().removeAll(services.read());
        if(audit) {
            System.out.println("PATROL_AUDIT locks="+locked.size()+" recents="+cards.size());
            for(Map.Entry<Integer,String> e:owners.entrySet()) {
                String name=e.getValue();
                System.out.println((candidates.containsKey(name)?"CANDIDATE ":"PROTECTED ")
                        +name+" "+groups.get(e.getKey())+" locked="+locked.contains(name)
                        +" recent="+cards.containsKey(name));
            }
        }
        return candidates;
    }

    void audit() throws Exception { scan(null,true); }

    void tick(long elapsed,Map<String,Platform.Tasks> cards) throws Exception {
        // Even a short-lived card seen between scans invalidates the old observation.
        if(!pending.isEmpty()) pending.keySet().removeAll(cards.keySet());
        if(elapsed<next) return;
        next=elapsed+INTERVAL_MS;
        try {
            Map<String,Group> current=scan(null,false);
            for(Iterator<Map.Entry<String,Group>> it=current.entrySet().iterator();it.hasNext();) {
                Map.Entry<String,Group> entry=it.next();
                String name=entry.getKey();
                Group group=entry.getValue();
                if(!group.matches(pending.get(name))) {
                    Quiet.log("PATROL_PENDING "+name+" "+group);
                    continue;
                }
                it.remove();
                if(group.matches(scan(group,false).get(name))) {
                    os.stop(name);
                    stops++;
                    Quiet.log("PATROL_FORCE_STOP "+name+" "+group);
                } else {
                    Quiet.log("PATROL_CANCEL "+name+" "+group);
                }
            }
            pending.clear();
            pending.putAll(current);
            if(failure!=null) Quiet.log("PATROL_RECOVERED");
            failure=null;
        } catch(IOException error) {
            pending.clear();
            failure=error.toString();
            Quiet.log("PATROL_FAILED "+failure);
            error.printStackTrace(System.out);
        }
    }

    String status() {
        String state=failure==null ? "待复核 "+pending.size() : "失败，已暂停清理 "+failure;
        return "后台巡检 · 每 "+INTERVAL_MS/1000+" 秒 · "+state+" · 本次运行已强停 "+stops+" 次";
    }
}
