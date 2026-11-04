package sh.pustka.tongs.task;

import org.gradle.work.DisableCachingByDefault;

/**
 * Starts the dedicated server from its unpacked jar. Tongs never accepts the Minecraft EULA on
 * anyone's behalf: on the first run the server writes eula.txt and stops until it says true.
 */
@DisableCachingByDefault(because = "Runs the game")
public abstract class RunServerTask extends GameRunTask {

    @Override
    protected String side() {
        return "server";
    }
}
