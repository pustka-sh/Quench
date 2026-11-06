package sh.pustka.quench.impl.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.FilePackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackCompatibility;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.world.flag.FeatureFlagSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Runs against Minecraft's real pack classes, on packs made in a temporary folder. */
class PackFingerprintsTest {
    @TempDir
    Path folder;

    @Test
    void aFolderPackChangesWithItsFiles() throws IOException {
        Path root = folder.resolve("stone-pack");
        Path texture = write(root.resolve("assets/minecraft/textures/block/stone.png"), new byte[] {1, 2, 3});
        String first = fingerprint(new PathPackResources(location("file/stone-pack"), root));

        // Packs are opened afresh for each reload, and the same files give the same fingerprint
        assertEquals(first, fingerprint(new PathPackResources(location("file/stone-pack"), root)));
        write(texture, new byte[] {1, 2, 3, 4});
        String edited = fingerprint(new PathPackResources(location("file/stone-pack"), root));
        assertNotEquals(first, edited);
        write(root.resolve("assets/minecraft/textures/block/dirt.png"), new byte[] {5});
        assertNotEquals(edited, fingerprint(new PathPackResources(location("file/stone-pack"), root)));
    }

    @Test
    void aZipPackChangesWithTheZip() throws IOException {
        Path zip = folder.resolve("stone-pack.zip");
        zip(zip, new byte[] {1, 2, 3});
        String first = fingerprint(zipPack(zip));

        assertEquals(first, fingerprint(zipPack(zip)));
        zip(zip, new byte[] {1, 2, 3, 4});
        Files.setLastModifiedTime(zip, FileTime.fromMillis(Files.getLastModifiedTime(zip).toMillis() + 5000));
        assertNotEquals(first, fingerprint(zipPack(zip)));
    }

    @Test
    void packsCountInTheirOrder() throws IOException {
        PathPackResources first = new PathPackResources(location("file/first"), Files.createDirectories(folder.resolve("first/assets/minecraft")));
        PathPackResources second = new PathPackResources(location("file/second"), Files.createDirectories(folder.resolve("second/assets/minecraft")));

        assertNotEquals(fingerprint(List.of(first, second)), fingerprint(List.of(second, first)));
    }

    @Test
    void aPackOfAnUnknownKindLeavesTheAtlasUncached() {
        assertNull(fingerprint(new MadeUpPack()));
    }

    private static String fingerprint(PackResources pack) {
        return fingerprint(List.of(pack));
    }

    /** Closed afterwards, since Windows won't delete a zip pack that's still open. */
    private static String fingerprint(List<PackResources> packs) {
        try (MultiPackResourceManager manager = new MultiPackResourceManager(PackType.CLIENT_RESOURCES, packs)) {
            return PackFingerprints.of(manager);
        }
    }

    private static PackLocationInfo location(String id) {
        return new PackLocationInfo(id, Component.literal(id), PackSource.DEFAULT, Optional.empty());
    }

    private PackResources zipPack(Path zip) {
        Pack.Metadata metadata = new Pack.Metadata(Component.literal("test"), PackCompatibility.COMPATIBLE, FeatureFlagSet.of(), List.of());
        PackResources pack = new FilePackResources.FileResourcesSupplier(zip).openResources(location("file/stone-pack.zip"), metadata)
                .findFirst().orElseThrow();
        assertNotNull(pack);
        return pack;
    }

    private static Path write(Path file, byte[] bytes) throws IOException {
        Files.createDirectories(file.getParent());
        return Files.write(file, bytes);
    }

    private static void zip(Path zip, byte[] texture) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("assets/minecraft/textures/block/stone.png"));
            out.write(texture);
            out.closeEntry();
        }
    }

    /** A pack of a kind Quench doesn't know how to fingerprint, as a mod might make. */
    private static final class MadeUpPack implements PackResources {
        @Override
        public IoSupplier<InputStream> getResource(PackType type, Identifier location) {
            return null;
        }

        @Override
        public void listResources(PackType type, String namespace, String path, ResourceOutput output) {
        }

        @Override
        public Set<String> getNamespaces(PackType type) {
            return Set.of("minecraft");
        }

        @Override
        public PackLocationInfo location() {
            return PackFingerprintsTest.location("made_up");
        }

        @Override
        public IoSupplier<InputStream> getRootResource(String... path) {
            return null;
        }

        @Override
        public <T> T getMetadataSection(MetadataSectionType<T> type) {
            return null;
        }

        @Override
        public void close() {
        }
    }
}
