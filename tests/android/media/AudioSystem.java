package android.media;
import java.util.*;
import java.util.regex.*;

public final class AudioSystem {
    private static final Pattern PARAM = Pattern.compile("oplusMuteStream=([34]):([0-9]+)[|](1[0-9]{4})");
    public static final List<String> calls = new ArrayList<>();
    public static final Map<Integer,Integer> tracks = new HashMap<>();
    public static int code;

    public static int setParameters(String command) {
        Matcher p = PARAM.matcher(command);
        if (!p.matches()) throw new AssertionError(command);
        calls.add(command);
        if (code == 0) {
            int pid = Integer.parseInt(p.group(2)), uid = Integer.parseInt(p.group(3));
            if (p.group(1).equals("4")) tracks.put(pid, uid);
            else tracks.remove(pid, uid);
        }
        return code;
    }
}
