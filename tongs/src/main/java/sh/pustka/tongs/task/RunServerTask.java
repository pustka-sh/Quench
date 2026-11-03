package sh.pustka.tongs.task;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;

import org.gradle.api.tasks.JavaExec;
import org.gradle.work.DisableCachingByDefault;

/**
 * Starts the dedicated server from its unpacked jar. Tongs never accepts the Minecraft EULA on
 * anyone's behalf: on the first run the server writes eula.txt and stops until it says true.
 */
@DisableCachingByDefault(because = "Runs the game")
public abstract class RunServerTask extends JavaExec {

    @Override
    public void exec() {
        try {
            Files.createDirectories(getWorkingDir().toPath());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        super.exec();
    }
}
