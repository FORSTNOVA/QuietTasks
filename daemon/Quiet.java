package dev.forstnova.quiet;

import android.app.ActivityManager.RunningAppProcessInfo;
import android.app.TaskStackListener;
import android.content.pm.ApplicationInfo;
import android.os.Binder;
import android.os.Looper;
import android.os.SystemClock;
import java.io.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** One serial owner. Only packages present in user 0 recents can become clients. */
public final class Quiet {
    private static final long REMOVAL_WINDOW_MS = 1600;
    private final Platform os = new Platform();
    private final Games games = new Games();
    private final Patrol patrol = new Patrol(os,RecentLocks::read,PatrolServices::read);
    private final MiniPrograms mini = new MiniPrograms(os);
    private final long started = SystemClock.elapsedRealtime();
    private final Path dir;
    private final UidAudio audio;
    private final KeepDisplay display;
    private final Semaphore signal = new Semaphore(0);
    private final Queue<Integer> removed = new ConcurrentLinkedQueue<>();
    private final Map<Integer,Long> removalEvents = new HashMap<>();
    private final Map<String,Client> clients = new LinkedHashMap<>();
    private final Map<String,Client> departed = new LinkedHashMap<>();
    private final Set<Client> waiting = new LinkedHashSet<>();
    private String previous = "";

    private static final class Client {
        final String pkg;
        final int uid;
        final Map<Integer,Hold> holds = new HashMap<>();
        int miniCount;
        Platform.Tasks tasks;
        int parked = -1;
        long expires;
        Sound sound=Sound.FOREGROUND;
        boolean game, failed;
        Client(String pkg, Platform.Tasks tasks) {
            this.pkg=pkg;
            this.tasks=tasks;
            uid=tasks.uid;
        }
    }

    private enum Sound {
        FOREGROUND(""), MUTED(" 静音"), PLAYER(" 媒体应用放行"), SESSION(" 媒体会话放行");
        final String label;
        Sound(String label) { this.label=label; }

        static Sound policy(String pkg,ApplicationInfo app,boolean visible,Set<Integer> sessions) {
            if(visible) return FOREGROUND;
            // Match the installed players even before a session exists, e.g. during a track change.
            if(pkg.equals("com.novaplayer.app") || pkg.equals("com.google.android.youtube")
                    || pkg.equals("org.telegram.group") || pkg.equals("org.telegram.messenger")
                    || pkg.equals("org.telegram.messenger.web")
                    || app.category==ApplicationInfo.CATEGORY_AUDIO || app.category==ApplicationInfo.CATEGORY_VIDEO)
                return PLAYER;
            if(app.category!=ApplicationInfo.CATEGORY_GAME && sessions.contains(app.uid)) return SESSION;
            return MUTED;
        }
    }

    private static final class Hold {
        final Binder token=new Binder();
        final String name;
        Hold(String name) { this.name=name; }
    }

    static void log(String s) {
        System.out.println(System.currentTimeMillis()+" "+s);
    }
    private static void write(Path path,String text) throws IOException {
        Path tmp=path.resolveSibling(path.getFileName()+".tmp");
        Files.write(tmp,text.getBytes(StandardCharsets.UTF_8));
        Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }

    private Quiet(Path path) throws Exception {
        dir=path;
        audio=new UidAudio(dir.toFile());
        display=new KeepDisplay(dir.toFile());
        os.listen(new TaskStackListener(){
            @Override public void onTaskStackChanged() { signal.release(); }
            @Override public void onTaskRemoved(int id) { removed.add(id); signal.release(); }
        });
    }

    private void unpark(Client c,boolean focus) throws Exception {
        if(MiniPrograms.WECHAT.equals(c.pkg)) mini.stop();
        display.restore(c.parked,c.pkg,focus);
        log("RESTORE "+c.pkg+" task="+c.parked+" focus="+focus);
        c.parked=-1;
    }

    private void release(Client c) throws Exception {
        waiting.remove(c);
        try (AutoCloseable priority = () -> releasePriority(c);
             AutoCloseable volume = () -> audio.restore(c.uid)) {
            if(c.parked>=0) unpark(c,false);
        }
    }

    private void releasePriority(Client c) throws Exception {
        if(!c.holds.isEmpty()) {
            for(RunningAppProcessInfo p:os.running()) {
                Hold hold=c.holds.get(p.pid);
                if(p.uid==c.uid && hold!=null && hold.name.equals(p.processName))
                    os.hold(p.pid,hold.token,false);
            }
            c.holds.clear();
        }
    }

    private void shutdown() throws Exception {
        mini.stop();
        Exception failure=null;
        for(Client c:clients.values()) {
            try {
                release(c);
            } catch(Exception error) {
                if(failure==null) failure=new Exception("停止时资源释放失败");
                failure.addSuppressed(error);
            }
        }
        if(failure!=null) throw failure;
        Files.deleteIfExists(dir.resolve("pid"));
    }

    // A card can disappear several hundred milliseconds before onTaskRemoved.
    // Join both observations in either order. Neither observation alone is enough.
    private void removals(Map<String,Platform.Tasks> tasks,long now) throws Exception {
        removalEvents.values().removeIf(deadline -> now>deadline);
        Integer id;
        while((id=removed.poll())!=null) removalEvents.put(id,now+REMOVAL_WINDOW_MS);
        for(Iterator<Client> it=clients.values().iterator();it.hasNext();) {
            Client c=it.next();
            Platform.Tasks t=tasks.get(c.pkg);
            if(t!=null && c.uid==t.uid) continue;
            boolean pushProtected=PushApps.PROTECTED.contains(c.pkg);
            if(!pushProtected && t==null && !c.tasks.showing && os.launcherOnTop()) {
                c.expires=now+REMOVAL_WINDOW_MS;
                departed.put(c.pkg,c);
            }
            release(c);
            it.remove();
            if(pushProtected) log("PUSH_RELEASE "+c.pkg+" uid="+c.uid);
            log("REMOVED "+c.pkg+" ids="+c.tasks.ids);
        }
        for(Iterator<Client> it=departed.values().iterator();it.hasNext();) {
            Client c=it.next();
            if(tasks.containsKey(c.pkg) || now>c.expires) {
                it.remove();
            } else if(!Collections.disjoint(c.tasks.ids,removalEvents.keySet())) {
                if(os.eligibleApp(c.pkg,c.uid)!=null && !os.tasks().containsKey(c.pkg)) {
                    os.stop(c.pkg);
                    log("FORCE_STOP "+c.pkg+" uid="+c.uid);
                }
                removalEvents.keySet().removeAll(c.tasks.ids);
                it.remove();
            }
        }
    }

    private void observe(Map<String,Platform.Tasks> tasks) throws Exception {
        Set<Integer> sessions=os.mediaUids();
        for(Map.Entry<String,Platform.Tasks> e:tasks.entrySet()) {
            String pkg=e.getKey();
            Platform.Tasks t=e.getValue();
            Client c=clients.get(pkg);
            ApplicationInfo app=os.eligibleApp(pkg,t.uid);
            if(app==null) {
                if(c!=null) {
                    release(c);
                    clients.remove(pkg);
                    log("OUT_OF_SCOPE "+pkg);
                }
                continue;
            }
            if(c==null) {
                c=new Client(pkg,t);
                clients.put(pkg,c);
                log("AUTO "+pkg+" uid="+t.uid);
            }
            c.game=games.allows(pkg,app);
            if(c.parked>=0 && (!c.game || !t.live.contains(c.parked) || t.onPrimary.contains(c.parked)
                    || t.ids.size()!=1 || t.showing)) unpark(c,false);

            // Never resurrect a pre-existing background task or an empty recent card.
            boolean sameTask=t.ids.equals(c.tasks.ids);
            boolean canPark=c.game && t.ids.size()==1 && !t.live.isEmpty() && !t.onPrimary.isEmpty()
                    && !t.showing && !t.sleeping && c.parked<0;
            if(!canPark || !sameTask) {
                waiting.remove(c);
                c.failed=false;
            } else if(c.tasks.showing) {
                waiting.add(c);
                log("ENQUEUE "+pkg);
            }
            c.tasks=t;
            Sound target=Sound.policy(pkg,app,t.showing,sessions);
            if(c.sound!=target) {
                if(target==Sound.MUTED) audio.mute(c.uid);
                if(c.sound==Sound.MUTED) audio.restore(c.uid);
                log("AUDIO "+c.pkg+" "+c.sound+" -> "+target);
                c.sound=target;
            }
        }
    }

    private void processes() throws Exception {
        if(clients.isEmpty()) {
            mini.clear();
            return;
        }
        List<RunningAppProcessInfo> running=os.running();
        Map<Integer,Client> byUid=new HashMap<>();
        for(Client c:clients.values()) {
            c.miniCount=0;
            byUid.put(c.uid,c);
        }
        Map<Integer,RunningAppProcessInfo> containers=new LinkedHashMap<>();
        Map<Integer,Client> live=new HashMap<>();
        for(RunningAppProcessInfo p:running) {
            Client c=byUid.get(p.uid);
            if(c==null) continue;
            if(MiniPrograms.matches(c.pkg,p.processName)) {
                c.miniCount++;
                containers.put(p.pid,p);
                continue;
            }
            live.put(p.pid,c);
            Hold old=c.holds.get(p.pid);
            if(old==null || !old.name.equals(p.processName)) {
                Hold hold=new Hold(p.processName);
                os.hold(p.pid,hold.token,true);
                c.holds.put(p.pid,hold);
                log("HOLD "+c.pkg+" pid="+p.pid);
            }
        }
        for(Client c:clients.values()) c.holds.keySet().removeIf(pid -> live.get(pid)!=c);
        audio.tick(running);
        if(containers.isEmpty()) mini.clear();
        else mini.tick(SystemClock.elapsedRealtime(),clients.get(MiniPrograms.WECHAT).tasks,containers);
    }

    private void schedule() throws Exception {
        Iterator<Client> it=waiting.iterator();
        while(it.hasNext() && display.hasCapacity()) {
            Client c=it.next();
            int task=c.tasks.ids.iterator().next();
            if(display.deferPark(task,c.pkg)) continue;
            it.remove();
            // An earlier transfer can take several seconds. Recheck package identity at handoff.
            ApplicationInfo app=os.eligibleApp(c.pkg,c.uid);
            if(app==null || !games.allows(c.pkg,app)) {
                log("CANCELLED "+c.pkg+" game eligibility changed");
                continue;
            }
            try {
                int target=display.park(task,c.pkg);
                c.parked=task;
                log("PARK "+c.pkg+" display="+target);
            } catch(KeepDisplay.Cancelled change) {
                log("CANCELLED "+c.pkg+" "+change.getMessage());
            } catch(KeepDisplay.ParkRejected rejection) {
                c.failed=true;
                log("PARK_FAILED "+c.pkg);
                rejection.printStackTrace(System.out);
            }
        }
    }

    private String state(Client c) {
        if(c.parked>=0) return "挂机";
        if(c.tasks.showing) return "前台";
        if(c.failed) return "挂机失败";
        if(waiting.contains(c)) return "排队";
        if(c.tasks.ids.size()>1) return "多任务";
        return "后台";
    }
    private void tick() throws Exception {
        display.retryReleases();
        games.refresh(SystemClock.elapsedRealtime());
        Map<String,Platform.Tasks> tasks=os.tasks();
        removals(tasks,SystemClock.elapsedRealtime());
        observe(tasks);
        processes();
        schedule();
        patrol.tick(SystemClock.elapsedRealtime()-started,tasks);
        StringBuilder state=new StringBuilder("静驻运行中 · 自动管理 · 当前 "+clients.size()+" 个应用\n");
        state.append(patrol.status()).append('\n');
        state.append(games.status());
        for(Client c:clients.values()) {
            String flags=PushApps.PROTECTED.contains(c.pkg)?" KM 推送保护 ":c.game?" KMSG ":" KMS ";
            state.append(c.pkg).append(flags).append(state(c))
                .append(c.sound.label).append(" 保活进程 ").append(c.holds.size());
            if(c.miniCount>0) state.append(" 小程序系统管理 ").append(c.miniCount).append(mini.status());
            state.append('\n');
        }
        if(!previous.contentEquals(state)) {
            previous=state.toString();
            write(dir.resolve("status"),previous);
        }
    }

    private String command(String cmd) throws Exception {
        if(cmd.startsWith("restore ")) {
            Client c=clients.get(cmd.substring(8));
            if(c==null || c.parked<0) return "该应用没有托管任务";
            unpark(c,true);
            return "OK";
        }
        // An upgrade releases the old daemon's displays. Only re-queue a matching live task.
        String[] parts=cmd.split(" ");
        if(parts.length!=3 || !parts[0].equals("repark") || !parts[2].matches("[0-9]{1,9}"))
            return "无效命令";
        Client c=clients.get(parts[1]);
        int task=Integer.parseInt(parts[2]);
        if(c==null || c.parked>=0 || c.tasks.ids.size()!=1 || !c.tasks.live.contains(task)
                || !c.tasks.onPrimary.contains(task) || c.tasks.showing || c.tasks.sleeping)
            return "任务已变更或不在后台";
        if(!c.game) return "仅游戏允许使用虚拟屏";
        c.failed=false;
        waiting.add(c);
        log("REPARK "+c.pkg+" task="+task);
        return "OK";
    }

    private void run() throws Exception {
        Path request=dir.resolve("request");
        try (AutoCloseable cleanup=this::shutdown) {
            tick();
            write(dir.resolve("pid"),Integer.toString(android.os.Process.myPid())+"\n");
            while(!Files.exists(dir.resolve("stop"))) {
                boolean command=Files.exists(request);
                String reply="OK";
                if(command) {
                    String cmd=new String(Files.readAllBytes(request),StandardCharsets.UTF_8).trim();
                    reply=command(cmd);
                }
                tick();
                if(command) {
                    Files.delete(request);
                    write(dir.resolve("reply"),reply+"\n");
                }
                signal.tryAcquire(400,TimeUnit.MILLISECONDS);
                signal.drainPermits();
                SystemClock.sleep(45);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        if(args.length==1 && args[0].equals("audit")) {
            Looper.prepareMainLooper();
            Platform platform=new Platform();
            Set<String> catalog=Games.read();
            System.out.println("GAMES_AUDIT ColorOS="+catalog.size()+" mode=games-only");
            new Patrol(platform,RecentLocks::read,PatrolServices::read).audit();
            new MiniPrograms(platform).audit();
            return;
        }
        if(args.length!=2 || !args[0].equals("run")) throw new IllegalArgumentException("run STATE_DIR");
        Looper.prepareMainLooper();
        Path path=Paths.get(args[1]);
        try (FileChannel channel=FileChannel.open(path.resolve("lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
             FileLock lock=channel.tryLock()) {
            if(lock==null) throw new IllegalStateException("守护进程已在运行");
            new Quiet(path).run();
        } catch(Exception error) {
            error.printStackTrace(System.out);
            throw error;
        }
    }
}
