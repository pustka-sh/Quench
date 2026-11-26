package sh.pustka.tongs.worker;

import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import sh.pustka.tongs.worker.ClassIndex.AnnotationInfo;
import sh.pustka.tongs.worker.ClassIndex.ClassInfo;
import sh.pustka.tongs.worker.ClassIndex.EnumValue;
import sh.pustka.tongs.worker.ClassIndex.MethodInfo;

/**
 * The listener half of the build-time index: every {@code @Listen} method of the mod, checked the
 * way Quench will bind it, so Quench never looks through a mod's classes for listeners.
 */
final class Listeners {
    static final String LISTEN = "Lsh/pustka/quench/api/event/Listen;";
    private static final String EVENT = "sh/pustka/quench/api/event/Event";
    private static final String CANCELLABLE = "sh/pustka/quench/api/event/Cancellable";
    private static final String CLIENT_EVENTS = "sh/pustka/quench/api/event/client/";

    private Listeners() {
    }

    /**
     * @param declared    listener classes quench.mod.json names, which must exist and have listeners
     * @param environment the mod's environment: {@code *}, {@code client} or {@code server}
     * @return an entry per listener, by class and then in the order the class declares them
     */
    static JsonArray index(List<String> declared, String environment, ClassIndex classes, Report report) {
        JsonArray index = new JsonArray();
        Set<String> withListeners = new HashSet<>();
        for (ClassInfo info : classes.own()) {
            for (MethodInfo method : info.methods()) {
                AnnotationInfo listen = ClassIndex.annotation(method.annotations(), LISTEN);
                if (listen != null) {
                    withListeners.add(info.binaryName());
                    JsonObject entry = check(info, method, listen, environment, classes, report);
                    if (entry != null) {
                        index.add(entry);
                    }
                }
            }
        }
        for (String className : declared) {
            if (classes.find(className.replace('.', '/')) == null) {
                report.error("quench.mod.json: the listener class " + className + " isn't a class in this mod or on its classpath");
            } else if (!withListeners.contains(className)) {
                report.warn("quench.mod.json lists " + className + " as a listener class, but it has no @Listen methods");
            }
        }
        return index;
    }

    private static JsonObject check(ClassInfo info, MethodInfo method, AnnotationInfo listen, String environment, ClassIndex classes,
                                    Report report) {
        String where = info.binaryName() + "." + method.name();
        if (!method.is(AccessFlag.STATIC)) {
            report.error(where + " has @Listen but isn't static; Quench calls listeners without an object, so make it static");
            return null;
        }
        MethodTypeDesc type = MethodTypeDesc.ofDescriptor(method.descriptor());
        if (type.parameterCount() != 1 || !type.returnType().equals(ConstantDescs.CD_void) || !type.parameterType(0).isClassOrInterface()) {
            report.error(where + " has @Listen, so it must take one parameter, the event it listens to, and return nothing");
            return null;
        }
        String descriptor = type.parameterType(0).descriptorString();
        String event = descriptor.substring(1, descriptor.length() - 1);
        String eventName = event.replace('/', '.');
        if (!classes.isSubtype(event, EVENT)) {
            report.error(where + " listens to " + eventName + ", which isn't one of Quench's events");
            return null;
        }
        if (event.startsWith(CLIENT_EVENTS) && environment.equals("server")) {
            report.warn(where + " listens to a client event, but the mod's environment is \"server\", so Tongs leaves it out");
            return null;
        }
        JsonObject entry = new JsonObject();
        entry.addProperty("method", where);
        entry.addProperty("event", eventName);
        if (listen.values().get("priority") instanceof EnumValue priority && !priority.name().equals("NORMAL")) {
            entry.addProperty("priority", priority.name().toLowerCase(Locale.ROOT));
        }
        if (Boolean.TRUE.equals(listen.values().get("receiveCancelled"))) {
            if (!classes.isSubtype(event, CANCELLABLE)) {
                report.warn(where + " asks for cancelled events, but " + eventName + " can't be cancelled");
            }
            entry.addProperty("receiveCancelled", true);
        }
        return entry;
    }
}
