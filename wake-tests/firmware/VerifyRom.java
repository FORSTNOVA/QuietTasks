package dev.forstnova.quiet;

import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.reference.MethodReference;
import com.android.tools.smali.dexlib2.iface.reference.FieldReference;
import org.objectweb.asm.ClassWriter;
import java.io.File;
import java.nio.file.*;
import java.util.*;

/** Emit signature-only JVM classes from the exact ROM DEX, then run production reflection. */
public final class VerifyRom extends ClassLoader {
    private final Map<String,ClassDef> rom = new HashMap<>();
    private final Set<String> sourceNames = new HashSet<>();
    private final Set<String> dependencies = new TreeSet<>();

    private static List<ClassDef> read(String file) throws Exception {
        var zip = DexFileFactory.loadDexContainer(new File(file), Opcodes.forApi(37));
        var classes = new ArrayList<ClassDef>();
        for (var name:zip.getDexEntryNames())
            classes.addAll(zip.getEntry(name).getDexFile().getClasses());
        return classes;
    }

    @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
        String path = name.replace('.', '/');
        ClassDef def = rom.get("L" + path + ";");
        if (def == null) throw new ClassNotFoundException(name);
        var w = new ClassWriter(0);
        w.visit(52, 1, path, null, "java/lang/Object", null);
        for (var f:def.getFields()) if (sourceNames.contains(f.getName()))
            w.visitField(1, f.getName(), f.getType(), null, null).visitEnd();
        for (var m:def.getMethods()) if (sourceNames.contains(m.getName())) {
            String desc = "(" + String.join("",m.getParameterTypes()) + ")" + m.getReturnType();
            w.visitMethod(0x101, m.getName(), desc, null, null).visitEnd();
        }
        w.visitEnd();
        byte[] bytes = w.toByteArray();
        return defineClass(name, bytes, 0, bytes.length);
    }

    private void checkApk(String file) throws Exception {
        boolean entry = false;
        for (var cls:read(file)) {
            if (!cls.getType().startsWith("Ldev/forstnova/quiet/"))
                throw new AssertionError("Unexpected APK class: " + cls);
            if (cls.getType().endsWith("/WakeHook;")) entry = true;
            for (var m:cls.getMethods()) {
                var body = m.getImplementation();
                if (body == null) continue;
                for (var ins:body.getInstructions()) if (ins instanceof ReferenceInstruction r) {
                    var ref = r.getReference();
                    if (!(ref instanceof MethodReference || ref instanceof FieldReference)) continue;
                    String s = ref.toString();
                    if (s.startsWith("Lde/robv/android/xposed/") || s.startsWith("Landroid/os/SystemProperties;"))
                        dependencies.add(s);
                }
            }
        }
        if (!entry || dependencies.isEmpty()) throw new AssertionError("Missing Xposed entry or references");
        for (String symbol:dependencies) {
            ClassDef def=rom.get(symbol.substring(0,symbol.indexOf("->")));
            var available=new HashSet<String>();
            for(var m:def.getMethods()) available.add(m.toString());
            for(var f:def.getFields()) available.add(f.toString());
            if (!available.contains(symbol)) throw new AssertionError("Unresolved dependency: " + symbol);
        }
    }

    public static void main(String[] args) throws Exception {
        var loader = new VerifyRom();
        for (int i=2; i<args.length; i++)
            for (var cls:read(args[i])) loader.rom.put(cls.getType(),cls);
        var names=java.util.regex.Pattern.compile("\"(\\w+)\"").matcher(Files.readString(Path.of(args[0])));
        while (names.find()) loader.sourceNames.add(names.group(1));
        var actual = new WakeFramework(loader);
        int count=0;
        for (var f:WakeFramework.class.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            Object value=Objects.requireNonNull(f.get(actual));
            System.out.println(value);
            count++;
        }
        loader.checkApk(args[1]);
        System.out.println("ROM contract passed: "+count+" reflected members, "
                +loader.dependencies.size()+" compiled Xposed/SystemProperties references");
    }
}
