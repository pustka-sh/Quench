package sh.pustka.tongs.task;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.JavaExec;
import org.gradle.work.DisableCachingByDefault;

import sh.pustka.tongs.minecraft.LaunchArguments;
import sh.pustka.tongs.minecraft.Platform;
import sh.pustka.tongs.minecraft.VersionMeta;

/**
 * Starts the Minecraft client with the arguments the official launcher would use, signed in
 * as an offline player. Singleplayer works; online-mode servers need a real account.
 */
@DisableCachingByDefault(because = "Runs the game")
public abstract class RunClientTask extends JavaExec {

    @Internal
    public abstract RegularFileProperty getVersionJson();

    @Internal
    public abstract DirectoryProperty getAssetsDirectory();

    /** Where LWJGL and other libraries extract their native code. */
    @Internal
    public abstract DirectoryProperty getNativesDirectory();

    @Internal
    public abstract Property<String> getUsername();

    @Internal
    public abstract Property<String> getLauncherVersion();

    @Override
    public void exec() {
        VersionMeta meta;
        try {
            meta = VersionMeta.read(getVersionJson().get().getAsFile().toPath());
            Files.createDirectories(getWorkingDir().toPath());
            Files.createDirectories(getNativesDirectory().get().getAsFile().toPath());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }

        String username = getUsername().get();
        Map<String, String> values = new HashMap<>();
        values.put("natives_directory", getNativesDirectory().get().getAsFile().getAbsolutePath());
        values.put("launcher_name", "tongs");
        values.put("launcher_version", getLauncherVersion().get());
        values.put("auth_player_name", username);
        values.put("auth_uuid", offlineUuid(username));
        values.put("auth_access_token", "0");
        values.put("version_name", meta.id());
        values.put("version_type", meta.type());
        values.put("game_directory", getWorkingDir().getAbsolutePath());
        values.put("assets_root", getAssetsDirectory().get().getAsFile().getAbsolutePath());
        values.put("assets_index_name", meta.assetIndex().id());

        Platform platform = Platform.current();
        Map<String, Boolean> features = Map.of();
        List<String> jvm = new ArrayList<>();
        jvm.addAll(LaunchArguments.jvm(LaunchArguments.select(meta.arguments("default-user-jvm"), platform, features), values));
        jvm.addAll(LaunchArguments.jvm(LaunchArguments.select(meta.arguments("jvm"), platform, features), values));
        // Arguments set on the task come last so they override the launcher defaults
        jvm.addAll(getJvmArgs());
        // Gradle moves -Xms/-Xmx out of the argument list into its heap settings, so setting
        // Mojang's defaults would silently replace a heap size configured on the task
        String minHeap = getMinHeapSize();
        String maxHeap = getMaxHeapSize();
        setJvmArgs(jvm);
        if (minHeap != null) {
            setMinHeapSize(minHeap);
        }
        if (maxHeap != null) {
            setMaxHeapSize(maxHeap);
        }

        List<String> game = new ArrayList<>(LaunchArguments.game(LaunchArguments.select(meta.arguments("game"), platform, features), values));
        game.addAll(getArgs());
        setArgs(game);

        super.exec();
    }

    /** The UUID Minecraft itself derives for an offline player name, without dashes as the launcher passes it. */
    private static String offlineUuid(String username) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + username).getBytes(StandardCharsets.UTF_8))
                .toString().replace("-", "");
    }
}
