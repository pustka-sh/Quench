package sh.pustka.quench.installer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Map;

/**
 * Mojang's download service, for the dedicated server jar. The installer never carries any of
 * Minecraft itself: it downloads it from Mojang on the machine it's installed on, and checks it
 * against the SHA-1 Mojang publishes for it.
 */
class Mojang {
    static final String VERSION_MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";

    private final String userAgent;
    private final Log log;

    Mojang(String quenchVersion, Log log) {
        this.userAgent = "Quench-Installer/" + quenchVersion;
        this.log = log;
    }

    /** Downloads a version's dedicated server, Mojang's bundler jar, to {@code target}. */
    void downloadServer(String minecraft, Path target) throws IOException {
        Map<String, Object> manifest = Json.object(Json.parse(text(VERSION_MANIFEST, null)), "Mojang's version list");
        Map<String, Object> entry = null;
        for (Object version : Json.array(manifest.get("versions"), "Mojang's version list")) {
            Map<String, Object> candidate = Json.object(version, "A version in Mojang's list");
            if (minecraft.equals(candidate.get("id"))) {
                entry = candidate;
            }
        }
        if (entry == null) {
            throw new InstallException("Mojang has no Minecraft version " + minecraft);
        }
        Map<String, Object> version = Json.object(Json.parse(text((String) entry.get("url"), (String) entry.get("sha1"))),
                "Minecraft " + minecraft + "'s version JSON");
        Map<String, Object> downloads = Json.object(version.get("downloads"), "Minecraft " + minecraft + "'s downloads");
        Map<String, Object> server = Json.object(downloads.get("server"), "Minecraft " + minecraft + "'s server download");
        String url = (String) server.get("url");
        String sha1 = (String) server.get("sha1");
        long size = Long.parseLong(server.get("size").toString());
        log.info("Downloading the Minecraft " + minecraft + " server from Mojang, " + (size + 512 * 1024) / (1024 * 1024) + " MB");
        download(url, target, sha1, size);
        log.info("Downloaded " + target.getFileName() + ", and its SHA-1 matches Mojang's");
    }

    private String text(String url, String sha1) throws IOException {
        byte[] bytes;
        try (InputStream in = open(url)) {
            bytes = Io.readAll(in);
        }
        if (sha1 != null && !Io.hash(bytes, "SHA-1").equals(sha1)) {
            throw new InstallException("What Mojang sent for " + url + " doesn't match its SHA-1; try again later");
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private void download(String url, Path target, String sha1, long size) throws IOException {
        Path parent = target.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path temp = Files.createTempFile(parent, target.getFileName().toString(), ".part");
        try {
            MessageDigest digest = Io.digest("SHA-1");
            long written = 0;
            try (InputStream in = open(url); OutputStream out = Files.newOutputStream(temp)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    out.write(buffer, 0, read);
                    digest.update(buffer, 0, read);
                    written += read;
                }
            }
            String actual = Io.hex(digest.digest());
            if (written != size || !actual.equals(sha1)) {
                throw new InstallException("The server Mojang sent doesn't match its published size and SHA-1"
                        + " (" + written + " bytes, " + actual + "); try again later");
            }
            Io.moveReplacing(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private InputStream open(String url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15_000);
        connection.setReadTimeout(60_000);
        connection.setRequestProperty("User-Agent", userAgent);
        int status;
        try {
            status = connection.getResponseCode();
        } catch (IOException e) {
            throw new InstallException("Couldn't reach " + new URL(url).getHost() + ": " + e.getMessage(), e);
        }
        if (status != 200) {
            connection.disconnect();
            throw new InstallException(url + " answered " + status + "; try again later");
        }
        return connection.getInputStream();
    }
}
