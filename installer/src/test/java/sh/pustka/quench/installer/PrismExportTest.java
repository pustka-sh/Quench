package sh.pustka.quench.installer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PrismExportTest {
    @TempDir
    Path temp;

    @Test
    void writesAnInstanceZipInTheFormPrismImports() throws IOException {
        Bundle bundle = Bundle.load();
        List<String> log = new ArrayList<>();
        PrismExport export = new PrismExport(bundle, log::add);
        Path zipFile = temp.resolve(export.defaultFileName());

        export.export(zipFile, false);

        try (ZipFile zip = new ZipFile(zipFile.toFile())) {
            String config = text(zip, "instance.cfg");
            assertTrue(config.startsWith("[General]\nConfigVersion=1.3\n"), config);
            assertTrue(config.contains("\nInstanceType=OneSix\n"), config);
            assertTrue(config.contains("\nname=Quench " + bundle.minecraft + "\n"), config);
            assertTrue(config.contains("\nJvmArgs=" + String.join(" ", JvmFlags.prism(null)) + "\n"), config);
            // Prism's INI reader takes a comma as a list separator
            assertTrue(!config.contains(","), config);

            Map<String, Object> pack = Json.object(Json.parse(text(zip, "mmc-pack.json")), "mmc-pack.json");
            assertEquals("1", pack.get("formatVersion").toString());
            List<Object> components = Json.array(pack.get("components"), "components");
            Map<String, Object> minecraft = Json.object(components.get(0), "Minecraft");
            assertEquals("net.minecraft", minecraft.get("uid"));
            assertEquals(bundle.minecraft, minecraft.get("version"));
            Map<String, Object> quench = Json.object(components.get(1), "Quench");
            assertEquals(PrismExport.UID, quench.get("uid"));
            assertEquals(bundle.quench, quench.get("version"));

            Map<String, Object> component = Json.object(Json.parse(text(zip, "patches/" + PrismExport.UID + ".json")), "component");
            assertEquals(PrismExport.UID, component.get("uid"));
            assertEquals(ClientInstall.MAIN_CLASS, component.get("mainClass"));
            Map<String, Object> requirement = Json.object(Json.array(component.get("requires"), "requires").get(0), "requirement");
            assertEquals("net.minecraft", requirement.get("uid"));
            assertEquals(bundle.minecraft, requirement.get("equals"));
            List<Object> libraries = Json.array(component.get("libraries"), "libraries");
            assertEquals(bundle.libraries.size(), libraries.size());
            for (int i = 0; i < libraries.size(); i++) {
                Bundle.Library library = bundle.libraries.get(i);
                Map<String, Object> entry = Json.object(libraries.get(i), "library");
                assertEquals(library.name, entry.get("name"));
                assertEquals("local", entry.get("MMC-hint"));
                // Prism looks for a local library in the instance's libraries folder, by artifact-version.jar
                ZipEntry jar = zip.getEntry("libraries/" + library.fileName());
                assertNotNull(jar, library.fileName());
                assertArrayEquals(bundle.read(library), zip.getInputStream(jar).readAllBytes());
            }

            assertNotNull(zip.getEntry("quench.png"), "Prism imports the icon named like the iconKey");
        }
        assertTrue(log.get(0).contains("Add Instance"), String.valueOf(log));
    }

    @Test
    void theInstanceKeepsAClassDataArchiveWhenAsked() throws IOException {
        Bundle bundle = Bundle.load();
        Path zipFile = temp.resolve("cds.zip");

        new PrismExport(bundle, line -> { }).export(zipFile, true);

        try (ZipFile zip = new ZipFile(zipFile.toFile())) {
            String config = text(zip, "instance.cfg");
            assertTrue(config.contains(" -XX:+AutoCreateSharedArchive -XX:SharedArchiveFile=.quench/quench-" + bundle.minecraft + ".jsa\n"),
                    config);
        }
    }

    private static String text(ZipFile zip, String name) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        assertNotNull(entry, name);
        return new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
    }
}
