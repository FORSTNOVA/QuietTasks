package dev.forstnova.quiet;

import android.content.Intent;
import android.content.pm.*;
import android.os.Build;
import android.util.Log;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;
import java.lang.reflect.InvocationTargetException;
import java.util.*;
import static de.robv.android.xposed.XposedBridge.invoke;

public final class WakeTest {
    static final String SERVICE="shouldPreventStartService", PROVIDER="shouldPreventStartProvider",
            BR="shouldPreventSendReceiver", MODE="sys.quiettasks.wake", READY="sys.quiettasks.ready";
    static final int FROM=10201, TO=10202;
    static int assertions;
    static void check(boolean b,String msg) {
        if(!b) throw new AssertionError(msg);
        assertions++;
    }
    static final class Token {
        String reason="QuietTasks";
        int pid;
        Token(int pid){this.pid=pid;}
    }
    static final class ProcessState {
        boolean visible, foreground, top, overlay;
        int current=10, set=10, pid;
        String adj;
        Object hold, source;
        long since;
        boolean getHasVisibleActivities(){return visible;}
        long getLastInvisibleTime(){return since;}
        int getCurProcState(){return current;}
        int getSetProcState(){return set;}
        int getPid(){return pid;}
        String getAdjType(){return adj;}
        Object getAdjSource(){return source;}
        Object getForcingToImportant(){return hold;}
        boolean getHasForegroundActivities(){return foreground;}
        boolean getHasTopUi(){return top;}
        boolean getHasOverlayUi(){return overlay;}
        Token raise(int id) {
            pid=id;
            current=set=8;
            adj="force-imp";
            Token token=new Token(pid);
            hold=source=token;
            return token;
        }
    }
    static final class UidRecord {
        int current=10, set=10;
        List<ProcessState> children=new ArrayList<>(Arrays.asList(new ProcessState(),new ProcessState()));
        boolean foreground, temp;
        int getCurProcState(){return current;}
        int getSetProcState(){return set;}
        int getNumOfProcs(){return children.size();}
        ProcessState getProcessRecordByIndex(int i){return children.get(i);}
        boolean getHasForegroundServices(){return foreground;}
        boolean isCurAllowListed(){return temp;}
    }
    static final class PackageState {
        int id;
        boolean shared, system, updated;
        PackageState(int uid){id=uid;}
        int getAppId(){return id;}
        boolean hasSharedUser(){return shared;}
        boolean isSystem(){return system;}
        boolean isUpdatedSystemApp(){return updated;}
    }
    static final class Activity {
        Object mProcLock=new Object();
        Activity mProcessList=this;
        Map<Integer,UidRecord> running=new HashMap<>();
        Map<String,PackageState> packages=new HashMap<>();
        boolean fail;
        UidRecord getUidRecordLOSP(int uid) {
            check(Thread.holdsLock(mProcLock),"lookup outside process lock");
            return running.get(uid);
        }
        Activity getPackageManagerInternal(){return this;}
        PackageState getPackageStateInternal(String name) {
            if(fail) throw new IllegalStateException("fixture snapshot unavailable");
            check(!Thread.holdsLock(mProcLock),"PM under process lock");
            return packages.get(name);
        }
    }
    static final class Record {
        String callerPackage="demo.from";
        int callingUid=FROM, realCallingUid=FROM, callerProcState=10;
        ProcessState callerApp;
        long enqueueRealTime=100_000;
        Intent intent=new Intent();
        ServiceInfo serviceInfo=new ServiceInfo();
        ProviderInfo mProviderInfo=new ProviderInfo();
    }
    static final class Manager {
        Activity mAms=new Activity();
        boolean shouldPreventStartService(Record s,int pid,int uid,ProcessState p,String pkg,Intent i,String type){throw new AssertionError();}
        boolean shouldPreventStartProvider(ProcessState p,Record c,ApplicationInfo a,String pkg,int uid){throw new AssertionError();}
        boolean shouldPreventSendReceiver(Record q,Record r,ResolveInfo i,Record f,String type){throw new AssertionError();}
    }
    static final class Loader extends ClassLoader {
        @Override public Class<?> loadClass(String name) throws ClassNotFoundException {
            switch(name) {
                case "com.android.server.am.OplusAppStartupManager": return Manager.class;
                case "com.android.server.am.ActivityManagerGlobalLock": return Object.class;
                case "com.android.server.am.ActivityManagerService$ImportanceToken": return Token.class;
                case "com.android.server.am.ProcessRecord": return ProcessState.class;
                case "com.android.server.am.ServiceRecord":
                case "com.android.server.am.ContentProviderRecord":
                case "com.android.server.am.BroadcastQueue":
                case "com.android.server.am.BroadcastFilter":
                case "com.android.server.am.BroadcastRecord": return Record.class;
                case "com.android.server.am.ActivityManagerService":
                case "com.android.server.am.ProcessList":
                case "android.content.pm.PackageManagerInternal": return Activity.class;
                case "com.android.server.am.UidRecord":
                case "com.android.server.am.psc.UidRecordInternal": return UidRecord.class;
                case "com.android.server.am.psc.ProcessRecordInternal": return ProcessState.class;
                case "com.android.server.pm.pkg.PackageState":
                case "com.android.server.pm.pkg.PackageStateInternal": return PackageState.class;
                default: throw new ClassNotFoundException(name);
            }
        }
    }
    Manager manager=new Manager();
    Activity am=manager.mAms;
    UidRecord caller=new UidRecord();
    Record record=new Record();
    ServiceInfo svc=record.serviceInfo;
    ProviderInfo provider=record.mProviderInfo;
    Intent intent=record.intent;
    ResolveInfo receiver=new ResolveInfo();
    PackageState source=new PackageState(FROM), target=new PackageState(TO);
    WakeTest(){
        svc.applicationInfo.uid=TO;
        provider.applicationInfo.uid=TO;
        receiver.activityInfo.applicationInfo.uid=TO;
        am.running.put(FROM,caller);
        am.packages.put(record.callerPackage,source);
        am.packages.put(svc.packageName,target);
    }
    boolean bind() throws Throwable {return service("bindService");}
    boolean service(String type) throws Throwable {
        return invoke(SERVICE,manager,false,false,record,42,record.callingUid,null,record.callerPackage,intent,type);
    }
    boolean provider() throws Throwable {
        return invoke(PROVIDER,manager,false,false,null,record,provider.applicationInfo,record.callerPackage,FROM);
    }
    boolean broadcast(String type) throws Throwable {
        return invoke(BR,manager,false,false,null,record,receiver,null,type);
    }

    void startup() throws Throwable {
        WakeHook entry=new WakeHook();
        LoadPackageParam p=new LoadPackageParam();
        p.classLoader=new Loader();
        p.packageName="demo.from";
        p.isFirstApplication=true;
        entry.handleLoadPackage(p);
        check(XposedBridge.methods.isEmpty(),"app process");
        p.packageName="android";
        System.setProperty("ro.build.display.id","other");
        try {
            entry.handleLoadPackage(p);
            throw new AssertionError("wrong ROM");
        } catch(IllegalStateException e){check(e.getMessage().contains("unsupported"),"ROM preflight");}
        System.setProperty("ro.build.display.id",Build.DISPLAY);
        XposedBridge.rejectBroadcast=true;
        try {
            entry.handleLoadPackage(p);
            throw new AssertionError("missing callback");
        } catch(IllegalStateException e){check(e.getMessage().contains(BR),"partial install");}
        System.setProperty(MODE,"on-051-1234");
        check(!bind() && !"051-1234".equals(System.getProperty(READY)),"partial registration disarmed");
        XposedBridge.rejectBroadcast=false;
        entry.handleLoadPackage(p);
        check(XposedBridge.methods.keySet().equals(new HashSet<>(Arrays.asList(SERVICE,PROVIDER,BR))),"only three entries");
        check("051-1234".equals(System.getProperty(READY)) && !bind(),"initially off");
        System.setProperty(MODE,"on-051-0001");
        check(!bind(),"old process");
        System.setProperty(MODE,"audit-051-1234");
        intent.action="demo.notforlog";
        check(!bind() && Log.last.contains("AUDIT BIND") && !Log.last.contains(intent.action),"private audit");
        check(!provider() && Log.last.contains("AUDIT PROVIDER"),"provider audit");
        check(!broadcast("startProcess") && Log.last.contains("AUDIT BROADCAST"),"broadcast audit");
        System.setProperty(MODE,"on-051-1234");
        check(bind() && Log.last.contains("BLOCK BIND"),"cold bind");
        check(Log.last.equals("QuietWake BLOCK BIND demo.from -> demo.worker/demo.worker.ColdEntry"),
                "no sensitive context in log");
        check(service("startService") && Log.last.contains("BLOCK START"),"cold start");
        check(provider() && Log.last.contains("BLOCK PROVIDER"),"cold provider");
        check(broadcast("startProcess") && Log.last.contains("BLOCK BROADCAST"),"cold receiver");
        check(!service("actionBlk") && !broadcast("skipSpecialBroadcast"),"probe or warm path");
        check(invoke(SERVICE,manager,true,false),"preserve ROM denial");
        check(!invoke(BR,manager,false,true),"preserve ROM exception");
        System.setProperty(MODE,"off");
        check(!bind() && !provider() && !broadcast("startProcess"),"disable");
        System.setProperty(MODE,"on-051-1234");
    }
    void states() throws Throwable {
        for(int state=-1;state<=21;state++) {
            caller.current=state;
            check(bind()==(state>=10 && state<=19 && state!=14),"current "+state);
        }
        caller.current=19;
        caller.set=2; check(!bind(),"still foreground at last commit");
        caller.set=19;
        ProcessState sibling=caller.children.get(1);
        sibling.visible=true; check(!bind(),"visible sibling");
        sibling.visible=false;
        sibling.since=Long.MAX_VALUE; check(!provider(),"visible sentinel");
        sibling.since=70_001; check(!provider(),"sibling in grace period");
        sibling.since=70_000; check(provider(),"grace elapsed");
        sibling.since=0; check(bind(),"background-only job has no UI grace");
        check(!WakePolicy.recentlyVisible(1,0),"initial process at boot");
        caller.foreground=true; check(!bind(),"foreground service");
        caller.foreground=false;
        caller.temp=true; check(!bind(),"temporary allowlist");
        caller.temp=false;
        am.running.put(TO,new UidRecord());
        check(!bind() && !provider() && !broadcast("startProcess"),"target UID already running");
        am.running.clear();
        check(!bind(),"caller already gone");
    }
    void heldBackground() throws Throwable {
        ProcessState p=caller.children.get(0), other=caller.children.get(1);
        caller.current=caller.set=record.callerProcState=8;
        record.callerApp=p;
        check(!bind() && !provider() && !broadcast("startProcess"),"UID state 8 alone");
        Token t=p.raise(42);
        check(!WakePolicy.background(8),"genuine transient is still exempt");
        check(bind() && service("startService") && provider() && broadcast("startProcess"),"held cold starts");
        check(p.hold==t && p.source==t && p.current==8 && p.set==8,"hold untouched");
        System.setProperty(MODE,"audit-051-1234");
        check(!bind() && Log.last.contains("AUDIT BIND"),"audit held");
        System.setProperty(MODE,"on-051-1234");
        t.reason="QuietTasks2"; check(!bind(),"another token reason");
        t.reason="QuietTasks"; t.pid++; check(!provider(),"reused PID");
        t.pid--; p.source=new Token(42); check(!bind(),"adjustment from different token");
        p.source=t; p.adj="has-overlay-ui"; check(!bind(),"token present but not causing state");
        p.adj="force-imp"; p.hold=p.source=new Object(); check(!bind(),"another token type");
        p.hold=p.source=null; check(!bind(),"missing token");
        p.hold=p.source=t;
        p.foreground=true; check(!bind(),"held foreground activity");
        p.foreground=false; other.overlay=true; check(!provider(),"sibling overlay");
        other.overlay=false; other.top=true; check(!bind(),"sibling top UI");
        other.top=false; other.visible=true; check(!bind(),"sibling visible");
        other.visible=false; other.since=70_001; check(!bind(),"held UI grace");
        other.since=70_000; check(bind(),"held grace boundary");
        record.enqueueRealTime=99_999; check(!broadcast("startProcess"),"queued in grace");
        record.enqueueRealTime=100_000; check(broadcast("startProcess"),"queued at boundary");
        other.since=0; record.enqueueRealTime=0; check(!broadcast("startProcess"),"no queue time");
        record.enqueueRealTime=100_000;
        caller.temp=true; check(!bind(),"held allowlist");
        caller.temp=false; caller.foreground=true; check(!bind(),"held foreground service");
        caller.foreground=false; caller.set=10; check(!provider(),"UID change not committed");
        caller.set=8; p.set=10; check(!bind(),"process change not committed");
        p.set=8; other.current=other.set=2; check(!bind(),"foreground sibling");
        other.current=other.set=8; check(!bind(),"non-held transient sibling");
        other.raise(99); check(bind(),"two held siblings");
        record.callerApp=new ProcessState(); check(!broadcast("startProcess"),"sender replaced");
        record.callerApp=null; check(!broadcast("startProcess"),"missing transient sender");
        record.callerApp=p; record.callerProcState=2; check(!broadcast("startProcess"),"sent in foreground");
        record.callerProcState=8; intent.action="demo.PUSH_DELIVERY";
        check(!broadcast("startProcess"),"held push");
        intent.action="demo.AUTH_CALLBACK"; check(!bind(),"held auth");
        intent.action=null; am.running.put(TO,new UidRecord());
        check(!bind() && !provider() && !broadcast("startProcess"),"held to warm UID");
        am.running.remove(TO);
        caller.current=caller.set=10;
        check(!broadcast("startProcess"),"transient origin no longer verifiable");
    }
    void identities() throws Throwable {
        for(int uid:new int[]{0,1000,9999,TO,20000,99100,110302}) {
            record.callingUid=uid; check(!bind(),"caller UID "+uid);
            check(!WakePolicy.appPair(FROM,uid==TO?FROM:uid),"target UID "+uid);
        }
        record.callingUid=FROM;
        source.shared=true; check(!bind(),"shared source");
        source.shared=false; target.shared=true; check(!provider(),"shared target");
        target.shared=false; target.updated=true; check(!bind(),"system update");
        target.updated=false; target.system=true; check(!broadcast("startProcess"),"system target");
        target.system=false; source.system=true; check(!bind(),"system caller");
        source.system=false; source.id++; check(!bind(),"caller replaced");
        source.id--; target.id++; check(!bind(),"target replaced");
        target.id--; check(bind(),"matching identities");
        svc.exported=false; check(!bind(),"non-exported");
        svc.exported=true;
        record.callerPackage=null; check(!bind(),"unattributed");
        record.callerPackage="demo.from";
        am.packages.clear(); check(!provider(),"uninstalled");
    }
    void handoff() throws Throwable {
        for(String action:new String[]{"android.intent.action.VIEW","android.intent.action.SEND",
                "com.google.android.c2dm.intent.RECEIVE","com.google.firebase.MESSAGING_EVENT",
                "com.heytap.mcs.action.RECEIVE_MCS_MESSAGE","com.coloros.mcs.action.RECEIVE_MCS_MESSAGE",
                "cn.jpush.android.intent.MESSAGE_RECEIVED","com.tencent.android.tpush.action.PUSH_MESSAGE",
                "com.example.LOGIN","vendor.PAY","org.example.oauth","com.example.SHARE","demo.Callback"}) {
            intent.action=action;
            check(!bind() && !broadcast("startProcess"),action);
        }
        intent.action=null; intent.data="demo://private"; check(!bind(),"URI");
        intent.data=null; intent.clip="private"; check(!bind(),"clip");
        intent.clip=null;
        for(int flags:new int[]{1,2,Intent.FLAG_RECEIVER_FOREGROUND}) {
            intent.flags=flags; check(!broadcast("startProcess"),"flags "+flags);
        }
        intent.flags=0;
        record.realCallingUid=1000; check(!broadcast("startProcess"),"delegated broadcast");
        record.realCallingUid=FROM; record.callerProcState=2; check(!broadcast("startProcess"),"queued while visible");
        provider.grantUriPermissions=true; check(!provider(),"grants");
        provider.grantUriPermissions=false; provider.readPermission="android.permission.MANAGE_DOCUMENTS";
        check(!provider(),"documents");
        provider.readPermission=null; provider.name="demo.ShareProvider"; check(!provider(),"share provider");
        for(String pkg:PushApps.PROTECTED) {
            check(!WakePolicy.candidate("demo.from",pkg,"demo.Entry",null),"incoming "+pkg);
            check(!WakePolicy.candidate(pkg,"demo.worker","demo.Entry",null),"outgoing "+pkg);
        }
        for(String pkg:new String[]{"com.google.android.gms","com.heytap.mcs","com.xiaomi.xmsf",
                "com.eg.android.AlipayGphone","com.smartvpn.client","com.tencent.soter.soterserver"})
            check(!WakePolicy.candidate(pkg,"demo.worker","demo.Entry",null),"protected "+pkg);
    }
    void cleanup() throws Throwable {
        record.callerPackage="com.coloros.phonemanager";
        svc.packageName="com.ss.android.ugc.aweme";
        svc.name="com.oplus.phonemanager.appselfclean.service.AppSelfCleanService";
        intent.action="com.oplus.phonemanager.appselfclean.service";
        am.packages.put(record.callerPackage,source);
        am.packages.put(svc.packageName,target);
        source.updated=true;
        check(bind(),"specific cleanup service");
        caller.children.get(0).since=99_900; check(!bind(),"manual cleanup just left UI");
        caller.children.get(0).since=0; check(bind(),"auto cleanup job can trigger immediately");
        check(!service("startService"),"other operation");
        caller.current=2; check(!bind(),"manual cleanup");
        caller.current=10; svc.name+="Extra"; check(!bind(),"other component");
    }
    void failure() throws Throwable {
        am.fail=true;
        try {
            bind();
            throw new AssertionError("failure swallowed");
        } catch(InvocationTargetException e) {
            check(e.getCause().getMessage().contains("snapshot"),"reported cause");
        }
        check(Log.last.contains("FAILED") && "failed-1234".equals(System.getProperty(READY)),"visible failure");
        am.fail=false;
        check(!bind() && !provider(),"whole hook disarmed after failure");
    }
    public static void main(String[] args) throws Throwable {
        new WakeTest().startup();
        new WakeTest().states();
        new WakeTest().heldBackground();
        new WakeTest().identities();
        new WakeTest().handoff();
        new WakeTest().cleanup();
        new WakeTest().failure();
        System.out.println("QuietWake host suite passed, "+assertions+" assertions");
    }
}
