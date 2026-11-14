package sh.pustka.tongs.worker;

import java.lang.reflect.AccessFlag;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import sh.pustka.tongs.worker.ClassIndex.ClassInfo;
import sh.pustka.tongs.worker.ClassIndex.MethodInfo;

/**
 * The entrypoint half of the build-time index. Declared entrypoints are checked the way Quench will
 * load them, and the mod's classes that implement an initializer interface without being declared
 * are added, so Quench never has to look through a mod's classes for them.
 */
final class Entrypoints {
    /** Entrypoint kinds, in the order Quench runs them, with the interface each one implements. */
    static final Map<String, String> INTERFACES;

    static {
        Map<String, String> interfaces = new LinkedHashMap<>();
        interfaces.put("main", "sh/pustka/quench/api/ModInitializer");
        interfaces.put("client", "sh/pustka/quench/api/ClientModInitializer");
        interfaces.put("server", "sh/pustka/quench/api/DedicatedServerModInitializer");
        INTERFACES = interfaces;
    }

    private Entrypoints() {
    }

    /**
     * @param declared    the entrypoints quench.mod.json lists, by kind
     * @param environment the mod's environment: {@code *}, {@code client} or {@code server}
     * @param generate    whether to add the classes that implement an interface but aren't listed
     * @param added       filled with the entrypoints added, by kind
     * @return every entrypoint, by kind: the declared ones first, in their order, then the added ones by name
     */
    static Map<String, List<String>> index(Map<String, List<String>> declared, String environment, ClassIndex classes,
                                           boolean generate, Report report, Map<String, List<String>> added) {
        Map<String, List<String>> all = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> kind : declared.entrySet()) {
            String iface = INTERFACES.get(kind.getKey());
            for (String className : kind.getValue()) {
                checkDeclared(kind.getKey(), className, iface, classes, report);
            }
            all.put(kind.getKey(), new ArrayList<>(kind.getValue()));
            if (!runsOn(environment, kind.getKey()) && !kind.getValue().isEmpty()) {
                report.warn("quench.mod.json: the mod's environment is \"" + environment + "\", so its " + kind.getKey()
                        + " entrypoints never run");
            }
        }

        for (ClassInfo info : classes.own()) {
            if (info.is(AccessFlag.INTERFACE) || info.is(AccessFlag.ABSTRACT) || info.is(AccessFlag.SYNTHETIC)) {
                continue;
            }
            for (Map.Entry<String, String> kind : INTERFACES.entrySet()) {
                String className = info.binaryName();
                if (declared.getOrDefault(kind.getKey(), List.of()).contains(className) || !classes.isSubtype(info.name(), kind.getValue())) {
                    continue;
                }
                if (!generate) {
                    continue;
                }
                String type = simpleName(kind.getValue());
                if (!runsOn(environment, kind.getKey())) {
                    report.warn(className + " implements " + type + ", but the mod's environment is \"" + environment
                            + "\", so Tongs doesn't add it as an entrypoint");
                } else if (!info.is(AccessFlag.PUBLIC) || !hasPublicNoArgConstructor(info)) {
                    report.warn(className + " implements " + type + " but isn't a public class with a public constructor that "
                            + "takes no arguments, so Tongs doesn't add it as an entrypoint");
                } else {
                    all.computeIfAbsent(kind.getKey(), k -> new ArrayList<>()).add(className);
                    added.computeIfAbsent(kind.getKey(), k -> new ArrayList<>()).add(className);
                }
            }
        }
        // Kinds in the order Quench runs them, whatever order they were written or found in
        Map<String, List<String>> ordered = new LinkedHashMap<>();
        for (String kind : INTERFACES.keySet()) {
            if (all.containsKey(kind)) {
                ordered.put(kind, all.get(kind));
            }
        }
        return ordered;
    }

    private static void checkDeclared(String kind, String className, String iface, ClassIndex classes, Report report) {
        String where = "quench.mod.json: the " + kind + " entrypoint " + className;
        ClassInfo info = classes.find(className.replace('.', '/'));
        if (info == null) {
            String nested = nestedSpelling(className, classes);
            report.error(where + " isn't a class in this mod or on its classpath"
                    + (nested != null ? "; nested classes are written with $, as in " + nested : ""));
            return;
        }
        if (info.is(AccessFlag.INTERFACE) || info.is(AccessFlag.ABSTRACT)) {
            report.error(where + " is " + (info.is(AccessFlag.INTERFACE) ? "an interface" : "abstract") + ", so Quench can't create it");
        } else if (!info.is(AccessFlag.PUBLIC) || !hasPublicNoArgConstructor(info)) {
            report.error(where + " needs to be a public class with a public constructor that takes no arguments, so Quench can create it");
        }
        if (!classes.isSubtype(info.name(), iface)) {
            report.error(where + " doesn't implement " + iface.replace('/', '.'));
        }
    }

    /** {@code com.example.Outer$Inner} for {@code com.example.Outer.Inner}, if the mod or classpath has it. */
    private static String nestedSpelling(String className, ClassIndex classes) {
        String name = className.replace('.', '/');
        for (int dot = name.lastIndexOf('/'); dot > 0; dot = name.lastIndexOf('/', dot - 1)) {
            name = name.substring(0, dot) + '$' + name.substring(dot + 1);
            if (classes.find(name) != null) {
                return name.replace('/', '.');
            }
        }
        return null;
    }

    static boolean hasPublicNoArgConstructor(ClassInfo info) {
        for (MethodInfo method : info.methods()) {
            if (method.name().equals("<init>") && method.descriptor().equals("()V") && method.is(AccessFlag.PUBLIC)) {
                return true;
            }
        }
        return false;
    }

    private static boolean runsOn(String environment, String kind) {
        return kind.equals("main") || environment.equals("*") || environment.equals(kind);
    }

    private static String simpleName(String internalName) {
        return internalName.substring(internalName.lastIndexOf('/') + 1);
    }
}
