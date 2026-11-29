package sh.pustka.quench.impl.join;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Starts the game again with a server's profile and joins the server, for this game to exit
 * after. The new game gets the same Java, JVM flags, classpath and game arguments, which hold the
 * player's session, plus {@code -Dquench.profile} and {@code --quickPlayMultiplayer}.
 *
 * <p>It starts {@code QuenchClient} itself, not whatever launched this game: Prism's own entry
 * class, for one, reads its launch script from the launcher. The JVM flags and classpath go in an
 * argument file, so a long classpath can't make the command too long for Windows. A debugger's
 * agent is left out, since its port is still this game's while the new one starts.
 */
public final class Restart {
    static final String MAIN_CLASS = "sh.pustka.quench.launch.QuenchClient";
    private static volatile List<String> arguments = List.of();

    private Restart() {
    }

    /** Called by the launch code with the game's arguments, as it got them. */
    public static void init(List<String> args) {
        arguments = List.copyOf(args);
    }

    /** The JVM flags for the new game: this game's, without a profile, a debugger, or the game it waited for. */
    static List<String> jvmArguments(List<String> current, String profile, long parentPid) {
        List<String> jvm = new ArrayList<>();
        for (String arg : current) {
            if (arg.startsWith("-Dquench.profile=") || arg.startsWith("-Dquench.restart.after=")
                    || arg.startsWith("-agentlib:jdwp") || arg.startsWith("-Xrunjdwp") || arg.startsWith("-Xdebug")) {
                continue;
            }
            jvm.add(arg);
        }
        jvm.add("-Dquench.profile=" + profile);
        // The new game waits for this one to exit before loading, so the two don't run at once
        jvm.add("-Dquench.restart.after=" + parentPid);
        return jvm;
    }

    /** The game's arguments for the new game: any quick play target is replaced by the server. */
    static List<String> gameArguments(List<String> current, String address) {
        List<String> game = new ArrayList<>();
        for (int i = 0; i < current.size(); i++) {
            String arg = current.get(i);
            if (arg.startsWith("--quickPlayMultiplayer=") || arg.startsWith("--quickPlayRealms=") || arg.startsWith("--quickPlaySingleplayer=")) {
                continue;
            }
            if (arg.equals("--quickPlayMultiplayer") || arg.equals("--quickPlayRealms")) {
                i++;
                continue;
            }
            if (arg.equals("--quickPlaySingleplayer")) {
                // Its world name is optional
                if (i + 1 < current.size() && !current.get(i + 1).startsWith("--")) {
                    i++;
                }
                continue;
            }
            game.add(arg);
        }
        game.add("--quickPlayMultiplayer");
        game.add(address);
        return game;
    }

    /** An argument file as the java launcher reads it: each argument quoted on a line of its own. */
    static String argumentFile(List<String> arguments) {
        StringBuilder text = new StringBuilder();
        for (String arg : arguments) {
            text.append('"').append(arg.replace("\\", "\\\\").replace("\"", "\\\"")).append("\"\n");
        }
        return text.toString();
    }

    /**
     * Starts the new game. Its output is dropped: a launcher reading this game's output stops
     * once this game exits, and a pipe nobody reads would stall the new game's logging. It still
     * writes its {@code logs/latest.log}.
     *
     * @param scratch a folder for the argument file
     */
    static Process start(String profile, String address, Path scratch) throws IOException {
        if (arguments.isEmpty()) {
            throw new IOException("Quench wasn't given the game's arguments as it launched, so it can't start the game again");
        }
        ProcessHandle self = ProcessHandle.current();
        String java = self.info().command().orElse(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        List<String> launch = new ArrayList<>(jvmArguments(ManagementFactory.getRuntimeMXBean().getInputArguments(), profile, self.pid()));
        launch.add("-cp");
        launch.add(System.getProperty("java.class.path"));
        Files.createDirectories(scratch);
        Path file = scratch.resolve("restart.args");
        Files.writeString(file, argumentFile(launch), StandardCharsets.UTF_8);

        List<String> command = new ArrayList<>();
        command.add(java);
        command.add("@" + file.toAbsolutePath());
        command.add(MAIN_CLASS);
        command.addAll(gameArguments(arguments, address));
        return new ProcessBuilder(command)
                .directory(new File(System.getProperty("user.dir")))
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
    }
}
