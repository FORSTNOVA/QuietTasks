package dev.forstnova.quiet;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** Host tests for the real PKX110 XML reader. No Android device or framework needed. */
public final class RecentLocksTest {
    private static int assertions;

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        assertions++;
    }

    private static void write(Path path, String xml) throws IOException {
        Files.write(path, xml.getBytes(StandardCharsets.UTF_8));
    }

    private static void rejected(Path path, String scenario) throws IOException {
        try {
            RecentLocks.read(path);
            throw new AssertionError("Accepted " + scenario);
        } catch (IOException expected) {
            check(expected.getMessage().contains(path.toString()) && expected.getCause() != null,
                    scenario + " missing path or original error");
        }
    }

    public static void main(String[] args) throws Exception {
        Path file = Files.createTempFile("quiet-locks-", ".xml");
        try {
            String declaration = "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>";
            write(file, declaration + "<gs><p att=\"org.example.app\" /><p att=\"io.Other.pkg_2\" /></gs>");
            Set<String> first = RecentLocks.read(file);
            check(first.equals(new LinkedHashSet<>(Arrays.asList("org.example.app", "io.Other.pkg_2"))),
                    "PKX110 lock entries");
            write(file, "<gs>\n  <p att='app.fresh'></p>\n</gs>");
            check(RecentLocks.read(file).equals(Collections.singleton("app.fresh")), "Refresh on next read");
            check(first.size() == 2, "Old snapshot mutated");
            write(file, declaration + "<gs/>");
            check(RecentLocks.read(file).isEmpty(), "A valid empty list differs from a failed read");

            for (String invalid : Arrays.asList("", " ", declaration, "<wrong/>", "<gs version='2'/>",
                    "<gs><p att='app.good'/>", "<gs/><gs/>", "<gs><other att='app.good'/></gs>",
                    "<gs><p/></gs>", "<gs><p pkg='app.good'/></gs>",
                    "<gs><p att='app.good' extra='1'/></gs>",
                    "<gs><p att='app.one'><p att='app.two'/></p></gs>",
                    "<gs><p att='app.one'/><p att='app.one'/></gs>",
                    "<gs>app.good</gs>", "<gs><p att='app.good'>bad</p></gs>",
                    "<?other data?><gs/>", "<!DOCTYPE gs SYSTEM 'file:///no-such-file'><gs/>",
                    "<!DOCTYPE gs [<!ENTITY x 'app.good'>]><gs><p att='&x;'/></gs>")) {
                write(file, invalid);
                rejected(file, invalid);
            }
            for (String invalid : Arrays.asList("", "app", ".pkg", "app.", "app..pkg", "app.pkg#999",
                    "app.pkg:push", "app.space ", "app.12", "app.not-valid", "app.应用")) {
                write(file, "<gs><p att='app.good'/><p att='" + invalid + "'/></gs>");
                rejected(file, "bad package " + invalid);
            }
            Files.write(file, new byte[]{(byte)0xc0, (byte)0xaf});
            rejected(file, "invalid UTF-8");
            rejected(file.getParent(), "directory");
        } finally {
            Files.delete(file);
        }
        rejected(file, "missing lock file");
        System.out.println("RecentLocks passed " + assertions + " assertions");
    }
}
