package dev.forstnova.quiet;
import android.app.ActivityManager.RunningAppProcessInfo;
import android.media.AudioSystem;
import java.io.*;
import java.nio.file.*;
import java.util.*;
public class Verify {
    static void check(boolean ok) {if(!ok)throw new AssertionError();}
    public static void main(String[] args) throws Exception {
        File dir=Files.createTempDirectory(Paths.get("."),"state-").toFile();
        UidAudio a=new UidAudio(dir);
        List<RunningAppProcessInfo> pids=new ArrayList<>();
        pids.add(new RunningAppProcessInfo(123,10380));
        pids.add(new RunningAppProcessInfo(222,10388));
        a.mute(10380);
        a.tick(pids); a.tick(pids);
        check(AudioSystem.calls.equals(Arrays.asList("oplusMuteStream=4:123|10380")));
        pids.add(new RunningAppProcessInfo(234,10380));
        a.tick(pids);
        check(AudioSystem.calls.size()==2);
        a.restore(10380);
        check(AudioSystem.calls.size()==4);
        check(new File(dir,"audio").list().length==0);
        a.mute(10380);a.tick(pids);
        check(new File(dir,"audio").list().length==2);
        UidAudio b=new UidAudio(dir);
        check(AudioSystem.calls.size()==8);
        check(new File(dir,"audio").list().length==0);
        b.mute(10380);
        b.tick(pids);
        pids.remove(0);b.tick(pids);
        check(AudioSystem.calls.get(10).equals("oplusMuteStream=3:123|10380"));
        check(new File(dir,"audio").list().length==1);
        AudioSystem.code=-3;
        boolean failed=false;
        try {b.restore(10380);} catch(IllegalStateException e) {failed=e.getMessage().contains("status=-3");}
        check(failed);
        check(new File(dir,"audio").list().length==1);
        AudioSystem.code=0;
        UidAudio c=new UidAudio(dir);
        check(new File(dir,"audio").list().length==0);
        Files.delete(new File(dir,"audio").toPath());
        int n=AudioSystem.calls.size();
        c.mute(10380);
        failed=false;
        try {c.tick(pids);} catch(NoSuchFileException e) {failed=true;}
        check(failed && n==AudioSystem.calls.size());
        Files.delete(dir.toPath());
        System.out.println("PASS UID isolation, new/dead process, idempotence, restore, crash recovery, rejected restore and failed-write handling");
    }
}
