package dev.forstnova.quiet;

import java.io.IOException;
import java.util.*;

public final class PatrolServicesTest {
    private static final String IME="com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME";

    private static void invalid(String keyboard,String accessibility,String listeners,String vpn) {
        try {
            PatrolServices.parse(keyboard,accessibility,listeners,vpn);
            throw new AssertionError("invalid setting accepted");
        } catch(IOException error) {
            if(!error.getMessage().contains("Invalid")) throw new AssertionError(error);
        }
    }

    public static void main(String[] args) throws IOException {
        Set<String> protectedApps=PatrolServices.parse(IME,"org.a/.One:org.b/.Two",
                "org.b/.Listener:org.c/.Listener","org.vpn");
        if(!protectedApps.equals(new HashSet<>(Arrays.asList("com.google.android.inputmethod.latin",
                "org.a","org.b","org.c","org.vpn")))) throw new AssertionError(protectedApps);
        if(!PatrolServices.parse(IME,"null","","null").equals(
                Collections.singleton("com.google.android.inputmethod.latin"))) throw new AssertionError();
        invalid("null","null","null","null");
        invalid("","null","null","null");
        invalid(IME,"org.test/.One:bad","null","null");
        invalid(IME,"null","org.test/","null");
        invalid(IME,"null","null","org.vpn/app");
        invalid(IME,"null","Permission denied","null");
        System.out.println("PatrolServices passed 8 assertions");
    }
}
