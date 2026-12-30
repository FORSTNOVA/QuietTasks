package dev.forstnova.quiet;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Read only the specific user-0 settings needed to protect active integrations. */
final class PatrolServices {
    private static final Pattern PACKAGE=Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)*");

    private static String query(String... command) throws IOException,InterruptedException {
        Process process=new ProcessBuilder(command).redirectErrorStream(true).start();
        try(BufferedReader input=new BufferedReader(new InputStreamReader(
                process.getInputStream(),StandardCharsets.UTF_8))) {
            if(!process.waitFor(1500,TimeUnit.MILLISECONDS))
                throw new IOException("Timed out "+Arrays.toString(command));
            String value=input.readLine();
            if(process.exitValue()!=0 || value==null || input.readLine()!=null)
                throw new IOException("Failed "+Arrays.toString(command)+" exit="+process.exitValue());
            return value;
        } finally {
            if(process.isAlive()) process.destroyForcibly();
        }
    }

    private static String secure(String key) throws IOException,InterruptedException {
        return query("/system/bin/cmd","settings","--user","0","get","secure",key);
    }

    private static void components(Set<String> packages,String key,String value,boolean required)
            throws IOException {
        if(!required && (value.equals("null") || value.isEmpty())) return;
        for(String component:value.split(":",-1)) {
            int slash=component.indexOf('/');
            if(slash<1 || slash==component.length()-1 || slash!=component.lastIndexOf('/')
                    || !PACKAGE.matcher(component.substring(0,slash)).matches())
                throw new IOException("Invalid secure setting "+key);
            packages.add(component.substring(0,slash));
        }
    }

    static Set<String> parse(String keyboard,String accessibility,String listeners,String vpn)
            throws IOException {
        Set<String> packages=new HashSet<>();
        components(packages,"default_input_method",keyboard,true);
        components(packages,"enabled_accessibility_services",accessibility,false);
        components(packages,"enabled_notification_listeners",listeners,false);
        if(!vpn.equals("null") && !vpn.isEmpty()) {
            if(!PACKAGE.matcher(vpn).matches()) throw new IOException("Invalid always_on_vpn_app");
            packages.add(vpn);
        }
        return packages;
    }

    static Set<String> read() throws IOException,InterruptedException {
        String state=query("/system/bin/cmd","activity","get-started-user-state","0");
        if(!state.equals("RUNNING_UNLOCKED")) throw new IOException("主用户尚未解锁或状态异常 "+state);
        return parse(secure("default_input_method"),secure("enabled_accessibility_services"),
                secure("enabled_notification_listeners"),secure("always_on_vpn_app"));
    }
}
