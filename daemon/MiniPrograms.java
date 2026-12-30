package dev.forstnova.quiet;

import android.app.ActivityManager.RunningAppProcessInfo;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** WeChat keeps preloaded service processes bound even while its launcher is parked. */
final class MiniPrograms {
    static final String WECHAT="com.tencent.mm";
    private static final Pattern CONTAINER=Pattern.compile("com\\.tencent\\.mm:appbrand[0-9]+");
    private static final String HELPER="/data/adb/modules/quiet_tasks/mini_pageout";
    private static final long SAMPLE_MS=30_000, IDLE_MS=120_000;
    private final Platform os;
    private final Map<Integer,Idle> samples=new HashMap<>();
    private long next;
    private Process worker;
    private int workingPid;
    private long started;
    private boolean submitted;
    private Idle workingSlot;
    private String failure;

    MiniPrograms(Platform os) { this.os=os; }

    static boolean matches(String pkg,String name) {
        return WECHAT.equals(pkg) && CONTAINER.matcher(name).matches();
    }

    static final class Idle {
        private long start=-1, since=-1, last, cpu;
        private boolean handled;
        void reset() { since=-1; }
        void markHandled() { handled=true; }

        boolean observe(long now,long startTicks,long cpuTicks,boolean eligible) {
            if(startTicks!=start) {
                start=startTicks;
                handled=false;
                reset();
            }
            if(!eligible) reset();
            else if(since<0 || now-last>45_000 || cpuTicks-cpu>15) since=now;
            cpu=cpuTicks;
            last=now;
            return !handled && since>=0 && now-since>=IDLE_MS;
        }
    }

    private static final class Stat {
        final long start,cpu;
        Stat(int pid) throws IOException {
            Path file=Paths.get("/proc", Integer.toString(pid), "stat");
            String line=new String(Files.readAllBytes(file),StandardCharsets.US_ASCII);
            int end=line.lastIndexOf(')');
            if(end<1 || end+2>=line.length()) throw new IOException("Invalid "+file);
            String[] fields=line.substring(end+2).split(" ");
            if(fields.length<20) throw new IOException("Invalid "+file);
            try {
                start=Long.parseLong(fields[19]);
                cpu=Long.parseLong(fields[11])+Long.parseLong(fields[12]);
            } catch(NumberFormatException error) {
                throw new IOException("Bad CPU/start counters in "+file,error);
            }
        }
    }

    static boolean inBackground(Platform.Tasks t) {
        return t!=null && !t.showing && t.ids.size()==1 && t.live.size()==1 && t.wechatHome;
    }

    private boolean confirm(RunningAppProcessInfo p) throws Exception {
        Platform.Tasks t=os.tasks().get(WECHAT);
        if(!inBackground(t) || t.uid!=p.uid || os.eligibleApp(WECHAT,p.uid)==null
                || os.foregroundService(p.uid)) return false;
        for(RunningAppProcessInfo current:os.running())
            if(current.pid==p.pid && current.uid==p.uid && p.processName.equals(current.processName))
                return os.serviceOnly(current);
        return false;
    }

    private void finish() throws IOException {
        int code=worker.exitValue();
        try(BufferedReader lines=new BufferedReader(new InputStreamReader(
                worker.getInputStream(),StandardCharsets.UTF_8))) {
            String line=lines.readLine();
            if(!submitted || code!=0 || line==null || !line.startsWith("pid="+workingPid+" mappings="))
                throw new IOException("pid="+workingPid+" exit="+code+" "+line);
            workingSlot.markHandled();
            failure=null;
            Quiet.log("MINI_PAGEOUT "+line);
        } finally {
            worker=null;
        }
    }

    void stop() {
        if(worker!=null) {
            worker.destroyForcibly();
            workingSlot.reset();
            Quiet.log("MINI_CANCEL pid="+workingPid);
            worker=null;
        }
    }

    void clear() {
        stop();
        samples.clear();
        next=0;
        failure=null;
    }

    void tick(long now,Platform.Tasks task,Map<Integer,RunningAppProcessInfo> slots) throws Exception {
        samples.keySet().retainAll(slots.keySet());
        try {
            if(worker!=null && !worker.isAlive()) finish();
            if(!inBackground(task)) {
                stop();
                for(Idle idle:samples.values()) idle.reset();
                next=0;
                return;
            }
            for(RunningAppProcessInfo p:slots.values()) {
                if(!os.serviceOnly(p)) {
                    if(workingPid==p.pid) stop();
                    Idle idle=samples.get(p.pid);
                    if(idle!=null) idle.reset();
                }
            }
            if(worker!=null) {
                RunningAppProcessInfo current=slots.get(workingPid);
                if(current==null) stop();
                else if(now-started>15_000) throw new IOException("Helper timeout pid="+workingPid);
                else if(!submitted && worker.getInputStream().available()>0) {
                    int signal=worker.getInputStream().read();
                    if(signal!='!') throw new IOException("Helper not ready pid="+workingPid+" code="+signal);
                    if(confirm(current)) {
                        worker.getOutputStream().write('Y');
                        worker.getOutputStream().flush();
                        submitted=true;
                    } else stop();
                }
            }
            if(now<next) return;
            next=now+SAMPLE_MS;
            boolean foreground=os.foregroundService(task.uid);
            for(RunningAppProcessInfo p:slots.values()) {
                Idle idle=samples.computeIfAbsent(p.pid,k -> new Idle());
                Stat stat;
                try {
                    stat=new Stat(p.pid);
                } catch(NoSuchFileException gone) {
                    samples.remove(p.pid);
                    Quiet.log("MINI_EXIT "+gone);
                    continue;
                }
                if(!idle.observe(now,stat.start,stat.cpu,!foreground && os.serviceOnly(p))) continue;
                if(worker!=null) continue;
                if(!confirm(p)) {
                    idle.reset();
                    Quiet.log("MINI_RECHECK_CANCEL pid="+p.pid);
                    continue;
                }
                // Separate, short-lived helper. The task/audio listener must never block on swap I/O.
                workingPid=p.pid;
                workingSlot=idle;
                started=now;
                submitted=false;
                worker=new ProcessBuilder(HELPER,Integer.toString(p.pid),Integer.toString(p.uid),
                        p.processName,Long.toString(stat.start)).redirectErrorStream(true).start();
                Quiet.log("MINI_IDLE "+p.processName+" pid="+p.pid+" start="+stat.start);
            }
        } catch(IOException error) {
            stop();
            failure=error.toString();
            Quiet.log("MINI_FAILED "+failure);
            error.printStackTrace(System.out);
            for(Idle idle:samples.values()) idle.reset();
            next=now+SAMPLE_MS;
        }
    }

    String status() {
        if(failure!=null) return " 小程序整理失败 "+failure;
        return worker==null ? "" : " 内存整理中 "+workingPid;
    }

    void audit() throws Exception {
        Platform.Tasks task=os.tasks().get(WECHAT);
        if(task==null) {
            System.out.println("MINI_AUDIT no WeChat task");
            return;
        }
        System.out.println("MINI_AUDIT backgroundHome="+inBackground(task)
                +" foregroundService="+os.foregroundService(task.uid));
        for(RunningAppProcessInfo p:os.running()) {
            if(p.uid==task.uid && matches(WECHAT,p.processName)) {
                Stat stat=new Stat(p.pid);
                System.out.println("MINI_SYSTEM "+p.processName+" pid="+p.pid
                        +" serviceOnly="+os.serviceOnly(p)+" start="+stat.start+" cpu="+stat.cpu);
            }
        }
    }
}
