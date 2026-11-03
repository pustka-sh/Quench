package sh.pustka.tongs.task;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.UntrackedTask;

import sh.pustka.tongs.download.Download;
import sh.pustka.tongs.download.Downloader;
import sh.pustka.tongs.minecraft.Platform;
import sh.pustka.tongs.minecraft.VersionMeta;

/**
 * Downloads the game's textures, sounds and language files. Assets are content-addressed, so
 * any object the official launcher already has is linked from its store instead of downloaded.
 */
@UntrackedTask(because = "Checking thousands of content-addressed files directly is faster than snapshotting them")
public abstract class DownloadAssetsTask extends DefaultTask {
    private static final String RESOURCES = "https://resources.download.minecraft.net/";

    @Internal
    public abstract RegularFileProperty getVersionJson();

    @Internal
    public abstract DirectoryProperty getAssetsDirectory();

    @TaskAction
    public void download() throws IOException {
        VersionMeta meta = VersionMeta.read(getVersionJson().get().getAsFile().toPath());
        VersionMeta.AssetIndex index = meta.assetIndex();
        Path assets = getAssetsDirectory().get().getAsFile().toPath();
        Path indexFile = assets.resolve("indexes").resolve(index.id() + ".json");

        Downloader downloader = new Downloader(getLogger());
        downloader.download(new Download(index.url(), indexFile, index.sha1(), index.size()));

        JsonObject objects = JsonParser.parseString(Files.readString(indexFile)).getAsJsonObject().getAsJsonObject("objects");
        Path launcherObjects = launcherAssets().resolve("objects");
        Set<String> seen = new HashSet<>();
        List<Download> downloads = new ArrayList<>();
        int reused = 0;
        for (Map.Entry<String, JsonElement> entry : objects.entrySet()) {
            JsonObject object = entry.getValue().getAsJsonObject();
            String hash = object.get("hash").getAsString();
            if (!seen.add(hash)) {
                continue;
            }
            String relative = hash.substring(0, 2) + "/" + hash;
            Download download = new Download(URI.create(RESOURCES + relative),
                    assets.resolve("objects").resolve(relative), hash, object.get("size").getAsLong());
            if (Downloader.isPresent(download)) {
                continue;
            }
            if (reuse(launcherObjects.resolve(relative), download)) {
                reused++;
            } else {
                downloads.add(download);
            }
        }
        if (reused > 0) {
            getLogger().lifecycle("Tongs: reused {} assets from the Minecraft launcher", reused);
        }
        downloader.downloadAll("assets", downloads, 16);
    }

    /** Hard-links (or, across drives, copies) an object from the launcher if its hash checks out. */
    private static boolean reuse(Path source, Download download) {
        try {
            if (!Files.isRegularFile(source) || Files.size(source) != download.size()
                    || !Downloader.sha1(source).equalsIgnoreCase(download.sha1())) {
                return false;
            }
            Files.createDirectories(download.target().getParent());
            try {
                Files.createLink(download.target(), source);
            } catch (IOException | UnsupportedOperationException e) {
                Files.copy(source, download.target(), StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Where the official launcher keeps its assets on this OS. */
    private static Path launcherAssets() {
        Path home = Path.of(System.getProperty("user.home"));
        return switch (Platform.current().os()) {
            case "windows" -> {
                String appData = System.getenv("APPDATA");
                yield (appData != null ? Path.of(appData) : home.resolve("AppData/Roaming")).resolve(".minecraft/assets");
            }
            case "osx" -> home.resolve("Library/Application Support/minecraft/assets");
            default -> home.resolve(".minecraft/assets");
        };
    }
}
