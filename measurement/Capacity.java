import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import java.lang.reflect.Method;
import java.util.Arrays;

/** On-device, empty-display measurement. No daemon classes, task moves or audio changes. */
public final class Capacity {
    final Class<?> dm = Class.forName("android.hardware.display.DisplayManagerGlobal");
    final Object displays = dm.getMethod("getInstance").invoke(null);
    final Class<?> mm = Class.forName("com.oplus.miragewindow.OplusMirageWindowManager");
    final Object mirage = mm.getMethod("getInstance").invoke(null);
    final Method create = mm.getMethod("createVirtualDisplayDevice", Bundle.class);
    final Method release = mm.getMethod("releaseVirtualDisplayDevice", int.class);
    final Method mode = mm.getMethod("getMirageDisplayCastMode", int.class);
    int lastRelease;
    final Class<?> options = Class.forName("com.oplus.miragewindow.OplusMirageOptions");
    Capacity() throws Exception {}

    int[] ids() throws Exception {
        return (int[])dm.getMethod("getDisplayIds", boolean.class).invoke(displays, true);
    }
    Object info(int id) throws Exception {
        return dm.getMethod("getDisplayInfo", int.class).invoke(displays, id);
    }
    void close(int id) throws Exception {
        release.invoke(mirage, id);
        long deadline=SystemClock.elapsedRealtime()+4000;
        while(info(id)!=null || Arrays.stream(ids()).anyMatch(x->x==id)) {
            if(SystemClock.elapsedRealtime()>=deadline) throw new IllegalStateException("Release timeout "+id);
            SystemClock.sleep(40);
        }
        lastRelease=id;
        System.out.println("Released "+id);
    }
    void measure(int n,boolean hold) throws Exception {
        Object o=options.getMethod("makeAppKeepModeOptions").invoke(null);
        Object main=info(0);
        for(String key:new String[]{"XDpi","YDpi"})
            options.getMethod("set"+key,float.class).invoke(o, main.getClass().getField("physical"+key).getFloat(main));
        options.getMethod("setDensityDpi",int.class).invoke(o,main.getClass().getField("logicalDensityDpi").getInt(main));
        options.getMethod("setDisplayWidth",int.class).invoke(o,2640);
        options.getMethod("setDisplayHeight",int.class).invoke(o,1216);
        options.getMethod("setRefreshRate",int.class).invoke(o,5);
        int[] before=ids();
        int id=(int)create.invoke(mirage,options.getMethod("toBundle").invoke(o));
        System.out.println("APP_KEEP request "+n+" existing="+Arrays.toString(before)+" result="+id);
        if(id<0) {
            System.out.println("System service refused request "+n);
            return;
        }
        if(id==0 || Arrays.stream(before).anyMatch(v->v==id)) throw new IllegalStateException("Unexpected existing display "+id);
        try(AutoCloseable active=()->close(id)) {
            SystemClock.sleep(280);
            Object screen=info(id);
            if(screen==null) throw new IllegalStateException("Not published "+id);
            System.out.println(screen.getClass().getField("uniqueId").get(screen));
            if(hold && n==3) {
                System.out.println("Holding all three slots for queue test");
                SystemClock.sleep(20000);
            } else if(n<4) measure(n+1,hold);
        }
    }
    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        Capacity c=new Capacity();
        int[] before=c.ids();
        System.out.println("Before "+Arrays.toString(before));
        if(args.length>1 || args.length==1 && !args[0].equals("hold") && !args[0].equals("retire"))
            throw new IllegalArgumentException("Capacity [hold|retire]");
        c.measure(1,args.length==1 && args[0].equals("hold"));
        if(args.length==1 && args[0].equals("retire")) {
            int last=c.lastRelease;
            long start=SystemClock.elapsedRealtime();
            for(long target:new long[]{0,300,700,1200,1800,3000}) {
                long delay=target-(SystemClock.elapsedRealtime()-start);
                if(delay>0)SystemClock.sleep(delay);
                System.out.println("elapsed="+(SystemClock.elapsedRealtime()-start)+" mode="+c.mode.invoke(c.mirage,last));
                c.measure(4,false);
            }
        }
        int[] after=c.ids();
        System.out.println("After "+Arrays.toString(after));
        if(!Arrays.equals(before,after)) throw new IllegalStateException("Display inventory changed");
        System.out.println(Class.forName("android.app.TaskInfo").getField("effectiveUid"));
    }
}
