package sh.pustka.quench.impl.crash;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import sh.pustka.quench.impl.Mods;
import sh.pustka.quench.impl.content.Content;
import sh.pustka.quench.impl.event.Events;
import sh.pustka.quench.impl.event.ListenerException;

/**
 * Works out which mod a crash points at, from the exception alone: its stack trace, its causes
 * and what it suppressed, frame by frame from where it was thrown.
 * <ul>
 *   <li>A frame in a mod's own class, or in a Mixin handler a mod injected into a vanilla class
 *       (its name carries the mod's id), is strong evidence.</li>
 *   <li>A mod's entrypoint failing is strong evidence too; Quench names the mod when it wraps it.</li>
 *   <li>A frame in a vanilla class a mod's Mixin changed is weak evidence: the mod may have broken
 *       it, or it may only have been there.</li>
 * </ul>
 * With exactly one mod under strong evidence, that's the culprit. With more, or with only weak
 * evidence, the verdict is unclear and lists the candidates, nearest the error first, rather
 * than guessing. Quench's own game-side code counts as a candidate too, named {@code quench}.
 */
public final class CrashBlame {
    /** Quench itself, as a candidate. */
    public static final String QUENCH = "quench";
    /** How Mixin names what it injects: {@code handler$zza000$examplemod$onInit} and the like. */
    private static final Set<String> INJECTED = Set.of("handler", "redirect", "modify", "localvar", "constant",
            "wrapOperation", "wrapWithCondition", "wrapMethod", "modifyExpressionValue", "modifyReturnValue", "modifyReceiver");

    /** What Quench knows about where code comes from. */
    public interface Sources {
        /** The mod, or {@code quench}, whose own code a class is; null for Minecraft's, Java's or a library's. */
        String ownerOf(String className);

        /** The mods whose Mixins changed a class, each with those mixins' names. */
        Map<String, List<String>> mixinsOn(String className);

        /** Whether an id is a loaded mod's, so a Mixin handler's name can say whose it is. */
        boolean isMod(String id);
    }

    public enum Kind {
        /** The mod's own class is in the stack. */
        CODE,
        /** A Mixin handler the mod injected is in the stack. */
        MIXIN_HANDLER,
        /** The mod's entrypoint failed. */
        ENTRYPOINT,
        /** The mod's event listener threw, or couldn't be bound. */
        LISTENER,
        /** A class the mod's Mixin changed is in the stack. */
        MIXIN_TARGET;

        boolean strong() {
            return this != MIXIN_TARGET;
        }
    }

    /** One reason to suspect a mod: what was found, and where. */
    public record Evidence(String modId, Kind kind, String where) {
    }

    /**
     * @param culprits the mods suspected, nearest the error first: the one culprit when
     *                 {@code certain}, otherwise the candidates
     * @param evidence every reason found, nearest the error first
     */
    public record Verdict(List<String> culprits, boolean certain, List<Evidence> evidence) {
        public boolean nothingFound() {
            return culprits.isEmpty();
        }
    }

    private CrashBlame() {
    }

    public static Verdict blame(Throwable crash, Sources sources) {
        List<Evidence> evidence = new ArrayList<>();
        collect(crash, sources, evidence, Collections.newSetFromMap(new IdentityHashMap<>()));

        // In order of first appearance, nearest the error first
        Map<String, Integer> strong = new LinkedHashMap<>();
        Set<String> weak = new LinkedHashSet<>();
        for (int i = 0; i < evidence.size(); i++) {
            Evidence found = evidence.get(i);
            if (found.kind().strong()) {
                strong.putIfAbsent(found.modId(), i);
            } else {
                weak.add(found.modId());
            }
        }
        // Quench calls into mods all the time, running their entrypoints and hooking vanilla, so
        // its code only counts when it's nearer the error than any mod's
        Integer quench = strong.get(QUENCH);
        if (quench != null && strong.entrySet().stream().anyMatch(entry -> !entry.getKey().equals(QUENCH) && entry.getValue() < quench)) {
            strong.remove(QUENCH);
        }
        if (strong.size() == 1) {
            return new Verdict(List.copyOf(strong.keySet()), true, List.copyOf(evidence));
        }
        if (!strong.isEmpty()) {
            return new Verdict(List.copyOf(strong.keySet()), false, List.copyOf(evidence));
        }
        weak.remove(QUENCH);
        return new Verdict(List.copyOf(weak), false, List.copyOf(evidence));
    }

    /**
     * A throwable's frames and its causes', the root cause first, since that's where it was
     * thrown; then what each suppressed. A failed entrypoint goes before everything: Quench says
     * outright whose it was.
     */
    private static void collect(Throwable top, Sources sources, List<Evidence> evidence, Set<Throwable> seen) {
        List<Throwable> chain = new ArrayList<>();
        for (Throwable throwable = top; throwable != null && seen.add(throwable); throwable = throwable.getCause()) {
            chain.add(throwable);
        }
        for (Throwable throwable : chain) {
            if (throwable instanceof Mods.ModEntrypointException failed) {
                evidence.add(new Evidence(failed.modId(), Kind.ENTRYPOINT, failed.getMessage()));
            } else if (throwable instanceof ListenerException failed) {
                evidence.add(new Evidence(failed.modId(), Kind.LISTENER, failed.getMessage()));
            } else if (throwable instanceof Events.BindingException failed) {
                evidence.add(new Evidence(failed.modId(), Kind.LISTENER, failed.getMessage()));
            } else if (throwable instanceof Content.ContentException failed) {
                evidence.add(new Evidence(failed.modId(), Kind.ENTRYPOINT, failed.getMessage()));
            }
        }
        List<Throwable> suppressed = new ArrayList<>();
        for (int i = chain.size() - 1; i >= 0; i--) {
            frames(chain.get(i), sources, evidence);
            suppressed.addAll(List.of(chain.get(i).getSuppressed()));
        }
        for (Throwable other : suppressed) {
            collect(other, sources, evidence, seen);
        }
    }

    private static void frames(Throwable throwable, Sources sources, List<Evidence> evidence) {
        for (StackTraceElement frame : throwable.getStackTrace()) {
            String className = frame.getClassName();
            String where = className + "." + frame.getMethodName();
            String owner = sources.ownerOf(outerName(className));
            if (owner != null) {
                evidence.add(new Evidence(owner, Kind.CODE, where));
                continue;
            }
            String injector = injectedBy(frame.getMethodName(), sources);
            if (injector != null) {
                evidence.add(new Evidence(injector, Kind.MIXIN_HANDLER, where));
                continue;
            }
            sources.mixinsOn(className).forEach((mod, mixins) ->
                    evidence.add(new Evidence(mod, Kind.MIXIN_TARGET, className + ", changed by " + String.join(", ", mixins))));
        }
    }

    /** The mod whose Mixin injected a method, from the method's name, or null if it wasn't injected. */
    static String injectedBy(String methodName, Sources sources) {
        String[] parts = methodName.split("\\$");
        if (parts.length >= 4 && INJECTED.contains(parts[0]) && sources.isMod(parts[2])) {
            return parts[2];
        }
        return null;
    }

    /** A lambda's or hidden class's name without what the JVM adds, so its owner can be looked up. */
    static String outerName(String className) {
        int lambda = className.indexOf("$$Lambda");
        if (lambda >= 0) {
            return className.substring(0, lambda);
        }
        int hidden = className.indexOf('/');
        return hidden >= 0 ? className.substring(0, hidden) : className;
    }

    /**
     * The verdict as one line for the top of the report and the crash window.
     *
     * @param activity what the game was doing, as vanilla titles its reports: "Ticking entity"
     * @param names    a mod id's display name, such as "Example Mod (examplemod)"
     */
    public static String headline(Verdict verdict, String activity, Function<String, String> names) {
        String during = during(activity);
        if (verdict.certain()) {
            String culprit = verdict.culprits().getFirst();
            if (culprit.equals(QUENCH)) {
                return "Quench itself crashed" + during + ". That's a bug in Quench; please report it.";
            }
            return names.apply(culprit) + " crashed" + during + ". Update it or remove it.";
        }
        if (verdict.nothingFound()) {
            return "No mod's code was involved, so this crash" + during + " looks like a problem in Minecraft itself or in Quench.";
        }
        boolean strong = verdict.evidence().stream().anyMatch(found -> found.kind().strong());
        List<String> candidates = verdict.culprits().stream().map(names).toList();
        if (strong) {
            return "Quench can't tell which mod caused this crash" + during + ". Most likely " + joined(candidates) + ".";
        }
        return "No mod's own code is in this crash" + during + ", but " + joined(candidates).replace(" or ", " and ")
                + " changed classes in it with Mixins, so " + (candidates.size() == 1 ? "it" : "one of them") + " may be the cause.";
    }

    /** " while ticking entity" for a title that says what the game was doing, otherwise nothing. */
    static String during(String activity) {
        if (activity == null || activity.isBlank()) {
            return "";
        }
        String title = activity.trim();
        // Vanilla's titles that don't start with what it was doing
        switch (title) {
            case "Exception in server tick loop" -> {
                return " while running the server";
            }
            case "Watching Server" -> {
                return " while the server was frozen";
            }
            default -> {
            }
        }
        return title.split("\\s+")[0].endsWith("ing") ? " while " + title.toLowerCase(Locale.ROOT) : "";
    }

    private static String joined(List<String> names) {
        if (names.size() == 1) {
            return names.getFirst();
        }
        return String.join(", ", names.subList(0, names.size() - 1)) + " or " + names.getLast();
    }
}
