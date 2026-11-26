package sh.pustka.quench.impl;

import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.Optional;

/**
 * Which mod a class belongs to, by the jar or folder it was loaded from, for counting what mods
 * cost: their jobs, interners and time in the tick profiler. Each class is worked out once.
 */
public final class ModOwners {
    private static final ClassValue<Optional<String>> OWNERS = new ClassValue<>() {
        @Override
        protected Optional<String> computeValue(Class<?> type) {
            return Optional.ofNullable(find(type));
        }
    };
    private static final StackWalker STACK = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    private ModOwners() {
    }

    /** The mod's id, or null for a class that isn't a mod's, such as Minecraft's or Quench's own. */
    public static String of(Class<?> type) {
        return OWNERS.get(type).orElse(null);
    }

    /** The mod whose code is calling: the nearest mod class on this thread's stack, or null if there's none. */
    public static String caller() {
        return STACK.walk(frames -> frames.map(frame -> of(frame.getDeclaringClass())).filter(id -> id != null).findFirst()).orElse(null);
    }

    private static String find(Class<?> type) {
        String name = type.getName();
        if (name.startsWith("sh.pustka.quench.") || name.startsWith("net.minecraft.") || name.startsWith("com.mojang.")
                || name.startsWith("java.") || name.startsWith("jdk.")) {
            return null;
        }
        CodeSource source = type.getProtectionDomain().getCodeSource();
        if (source == null || source.getLocation() == null) {
            return null;
        }
        Path path;
        try {
            path = Path.of(source.getLocation().toURI()).toAbsolutePath().normalize();
        } catch (URISyntaxException | IllegalArgumentException e) {
            return null;
        }
        for (Mods.LoadedMod mod : Mods.all()) {
            for (Path modPath : mod.paths()) {
                Path root = modPath.toAbsolutePath().normalize();
                if (Files.isDirectory(root) ? path.startsWith(root) : path.equals(root)) {
                    return mod.id();
                }
            }
        }
        return null;
    }
}
