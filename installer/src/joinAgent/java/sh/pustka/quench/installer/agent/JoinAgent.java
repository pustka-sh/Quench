package sh.pustka.quench.installer.agent;

import java.io.IOException;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The join test's stand-in for the player, as a Java agent in the game. In the first game it
 * waits for Quench's join screen, ticks the box that trusts the mods' host, checks that this
 * enables Download, and presses it. In the game Quench restarts with the server's profile, it
 * waits until the player is in the world, records the mods loaded, and quits the game.
 *
 * <p>It writes what it sees to files in the folder named in its argument: {@code screen.txt},
 * {@code pressed.txt}, {@code joined.txt}, or {@code failed.txt}, and each game's process id.
 * It reaches the game through reflection, since the game's classes are in Quench's class loader.
 */
public final class JoinAgent {
    private static final long TIMEOUT_MS = 5 * 60 * 1000;

    private JoinAgent() {
    }

    public static void premain(String args, Instrumentation instrumentation) {
        Path folder = Path.of(args);
        boolean restarted = System.getProperty("quench.profile") != null;
        Thread thread = new Thread(() -> {
            try {
                Files.createDirectories(folder);
                write(folder, restarted ? "restarted.pid" : "first.pid", String.valueOf(ProcessHandle.current().pid()));
                watch(folder, instrumentation, restarted);
            } catch (Throwable e) {
                write(folder, "failed.txt", (restarted ? "restarted game: " : "first game: ") + e);
            }
        }, "Join test agent");
        thread.setDaemon(true);
        thread.start();
    }

    private static void watch(Path folder, Instrumentation instrumentation, boolean restarted) throws Exception {
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        Object minecraft = null;
        boolean pressed = false;
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(200);
            if (minecraft == null) {
                Class<?> type = loaded(instrumentation, "net.minecraft.client.Minecraft");
                minecraft = type == null ? null : type.getMethod("getInstance").invoke(null);
                continue;
            }
            Object screen = screen(minecraft);
            String screenName = screen == null ? "" : screen.getClass().getName();
            if (screenName.endsWith("DisconnectedScreen")) {
                write(folder, "failed.txt", (restarted ? "restarted game: " : "first game: ") + "disconnected: " + narration(screen));
                stop(minecraft);
                return;
            }
            if (!restarted && pressed && !(boolean) minecraft.getClass().getMethod("isRunning").invoke(minecraft)) {
                // The first game is closing for the restart: what's still running a few seconds on keeps it from exiting
                write(folder, "stopping.txt", String.valueOf(System.currentTimeMillis()));
                Thread.sleep(5_000);
                write(folder, "first-exit-threads.txt", threads());
                return;
            }
            if (!restarted && !pressed && screenName.equals("sh.pustka.quench.impl.join.JoinScreen")) {
                write(folder, "screen.txt", narration(screen));
                pressed = press(minecraft, screen, folder);
                if (!pressed) {
                    stop(minecraft);
                    return;
                }
            }
            if (restarted && screenName.equals("sh.pustka.quench.impl.join.JoinScreen")) {
                write(folder, "failed.txt", "restarted game: the join screen came up again: " + narration(screen));
                stop(minecraft);
                return;
            }
            if (restarted && field(minecraft, "player") != null && field(minecraft, "level") != null) {
                Class<?> mods = Class.forName("sh.pustka.quench.impl.Mods", true, minecraft.getClass().getClassLoader());
                List<?> all = (List<?>) mods.getMethod("all").invoke(null);
                StringBuilder ids = new StringBuilder();
                for (Object mod : all) {
                    ids.append(mod.getClass().getMethod("id").invoke(mod)).append('\n');
                }
                write(folder, "joined.txt", "profile=" + System.getProperty("quench.profile") + "\n" + ids);
                stop(minecraft);
                return;
            }
        }
        write(folder, "failed.txt", (restarted ? "restarted game" : "first game") + ": timed out");
        stop(minecraft);
    }

    /** On the game's own thread: the trust box ticked, Download checked to be enabled, then pressed. */
    private static boolean press(Object minecraft, Object screen, Path folder) throws Exception {
        Object[] outcome = new Object[1];
        Runnable press = () -> {
            try {
                Class<?> joinScreen = screen.getClass();
                Field go = joinScreen.getDeclaredField("go");
                go.setAccessible(true);
                Object button = go.get(screen);
                boolean activeBefore = (boolean) field(button, "active");
                Field checkboxField = joinScreen.getSuperclass().getDeclaredField("stopShowing");
                checkboxField.setAccessible(true);
                Object checkbox = checkboxField.get(screen);
                if (checkbox != null) {
                    Field selected = checkbox.getClass().getDeclaredField("selected");
                    selected.setAccessible(true);
                    selected.setBoolean(checkbox, true);
                }
                Method update = joinScreen.getDeclaredMethod("updateButton");
                update.setAccessible(true);
                update.invoke(screen);
                boolean activeAfter = (boolean) field(button, "active");
                outcome[0] = "trust box: " + (checkbox != null) + ", enabled before: " + activeBefore + ", after: " + activeAfter;
                if (activeAfter) {
                    Method start = joinScreen.getDeclaredMethod("start");
                    start.setAccessible(true);
                    start.invoke(screen);
                }
            } catch (ReflectiveOperationException e) {
                outcome[0] = e;
            }
        };
        minecraft.getClass().getMethod("execute", Runnable.class).invoke(minecraft, press);
        long deadline = System.currentTimeMillis() + 10_000;
        while (outcome[0] == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
        if (!(outcome[0] instanceof String text) || !text.endsWith("after: true")) {
            write(folder, "failed.txt", "first game: couldn't press Download: " + outcome[0]);
            return false;
        }
        write(folder, "pressed.txt", text);
        return true;
    }

    /** Every live thread that isn't a daemon, which keeps the JVM from exiting, with its stack. */
    private static String threads() {
        StringBuilder text = new StringBuilder();
        for (java.util.Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
            Thread thread = entry.getKey();
            text.append(thread.getName()).append(thread.isDaemon() ? " (daemon)" : "").append(' ').append(thread.getState()).append(System.lineSeparator());
            if (!thread.isDaemon()) {
                for (StackTraceElement frame : entry.getValue()) {
                    text.append("    at ").append(frame).append(System.lineSeparator());
                }
            }
        }
        return text.toString();
    }

    private static Class<?> loaded(Instrumentation instrumentation, String name) {
        for (Class<?> type : instrumentation.getAllLoadedClasses()) {
            if (type.getName().equals(name)) {
                return type;
            }
        }
        return null;
    }

    private static Object screen(Object minecraft) throws ReflectiveOperationException {
        Object gui = field(minecraft, "gui");
        return gui == null ? null : gui.getClass().getMethod("screen").invoke(gui);
    }

    private static String narration(Object screen) {
        try {
            Object text = screen.getClass().getMethod("getNarrationMessage").invoke(screen);
            return (String) text.getClass().getMethod("getString").invoke(text);
        } catch (ReflectiveOperationException e) {
            return screen.getClass().getName();
        }
    }

    private static Object field(Object target, String name) throws ReflectiveOperationException {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException e) {
                // Declared further up
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static void stop(Object minecraft) {
        if (minecraft == null) {
            return;
        }
        try {
            minecraft.getClass().getMethod("stop").invoke(minecraft);
        } catch (ReflectiveOperationException e) {
            // The test kills the game instead
        }
    }

    private static void write(Path folder, String name, String text) {
        try {
            Files.writeString(folder.resolve(name), text);
        } catch (IOException e) {
            // The test times out instead
        }
    }
}
