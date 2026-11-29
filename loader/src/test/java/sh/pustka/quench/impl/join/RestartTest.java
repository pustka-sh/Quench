package sh.pustka.quench.impl.join;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The command that starts the game again for a server's profile. */
class RestartTest {
    @TempDir
    Path folder;

    @Test
    void theJvmFlagsAreKeptWithTheProfileInstead() {
        List<String> current = List.of("-Xmx4G", "-Dquench.profile=old.example.com", "-Djava.library.path=C:\\natives dir",
                "-agentlib:jdwp=transport=dt_socket,address=5005", "-Dquench.restart.after=12", "-XX:+UseG1GC");

        assertEquals(List.of("-Xmx4G", "-Djava.library.path=C:\\natives dir", "-XX:+UseG1GC", "-Dquench.profile=play.example.com",
                "-Dquench.restart.after=42"), Restart.jvmArguments(current, "play.example.com", 42));
    }

    @Test
    void anyQuickPlayTargetIsReplacedByTheServer() {
        List<String> current = List.of("--username", "Player", "--quickPlaySingleplayer", "--accessToken", "secret",
                "--quickPlayMultiplayer", "old.example.com", "--quickPlayRealms=123", "--quickPlayPath", "quickPlay/log.json",
                "--quickPlaySingleplayer", "My World", "--gameDir", "C:\\game");

        assertEquals(List.of("--username", "Player", "--accessToken", "secret", "--quickPlayPath", "quickPlay/log.json",
                "--gameDir", "C:\\game", "--quickPlayMultiplayer", "play.example.com:25566"), Restart.gameArguments(current, "play.example.com:25566"));
    }

    @Test
    void theArgumentFileReadsBackAsJavaReadsIt() throws IOException {
        String text = Restart.argumentFile(List.of("-Dpath=C:\\Program Files\\x", "-Dquote=say \"hi\"", "-cp", "a.jar;b c.jar"));
        assertEquals("\"-Dpath=C:\\\\Program Files\\\\x\"\n\"-Dquote=say \\\"hi\\\"\"\n\"-cp\"\n\"a.jar;b c.jar\"\n", text);

        // Java's own launcher reads it back to the same arguments
        Path file = Files.writeString(folder.resolve("args"), Restart.argumentFile(List.of("-Dquench.test.path=C:\\Program Files\\x y",
                "-Dquench.test.quote=say \"hi\"")));
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        ProcessBuilder builder = new ProcessBuilder(java.toString(), "@" + file, "-XshowSettings:properties", "-version").redirectErrorStream(true);
        String output = new String(builder.start().getInputStream().readAllBytes());
        assertEquals(true, output.contains("quench.test.path = C:\\Program Files\\x y"), output);
        assertEquals(true, output.contains("quench.test.quote = say \"hi\""), output);
    }
}
