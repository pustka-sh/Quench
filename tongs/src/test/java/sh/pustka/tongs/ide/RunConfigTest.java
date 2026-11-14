package sh.pustka.tongs.ide;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import sh.pustka.tongs.task.GenerateIntellijRunsTask;

class RunConfigTest {
    private static final LaunchSpec CLIENT = new LaunchSpec("client", Path.of("/jdks/jdk-25/bin/java"),
            List.of("-Xmx4G", "-Dquench.devMod=/mod/build/tongs/mod:/mod/build/classes/java/main", "-Dname=has space", "-Dq=say \"hi\""),
            List.of("/repo/minecraft-client-26.3.jar", "/repo/lwjgl.jar"), "sh.pustka.quench.launch.QuenchClient",
            List.of("--username", "Dev", "--gameDir", "/mod/run & more"), Path.of("/mod/run"));

    /** IntelliJ splits a parameter line on spaces, except inside quotes, where \" is a quote. */
    private static List<String> intellijSplit(String line) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        boolean any = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\\' && quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                current.append('"');
                i++;
            } else if (c == '"') {
                quoted = !quoted;
                any = true;
            } else if (c == ' ' && !quoted) {
                if (any || !current.isEmpty()) {
                    parts.add(current.toString());
                }
                current.setLength(0);
                any = false;
            } else {
                current.append(c);
            }
        }
        if (any || !current.isEmpty()) {
            parts.add(current.toString());
        }
        return parts;
    }

    @Test
    void argumentsSurviveIntellijsSplitting() {
        List<String> arguments = List.of("plain", "with space", "quote\"inside", "", "C:\\Users\\a b\\x");
        assertEquals(arguments, intellijSplit(IntellijRunConfig.join(arguments)));
    }

    @Test
    void intellijConfigurationLaunchesTheSpec() throws Exception {
        IntellijRunConfig config = new IntellijRunConfig("example-mod Client", "quench.example-mod.main", CLIENT, Path.of("/mod"),
                List.of("classes", "downloadAssets"), List.of("/repo/minecraft-client-26.3.jar"), List.of("/repo/minecraft-server-26.3.jar"));
        Document xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new InputSource(new StringReader(config.toXml())));

        Element configuration = (Element) xml.getElementsByTagName("configuration").item(0);
        assertEquals("example-mod Client", configuration.getAttribute("name"));
        assertEquals("Application", configuration.getAttribute("type"));
        assertEquals("sh.pustka.quench.launch.QuenchClient", option(xml, "MAIN_CLASS_NAME"));
        assertEquals(CLIENT.jvmArgs(), intellijSplit(option(xml, "VM_PARAMETERS")));
        assertEquals(CLIENT.args(), intellijSplit(option(xml, "PROGRAM_PARAMETERS")));
        assertEquals(Path.of("/jdks/jdk-25").toString(), option(xml, "ALTERNATIVE_JRE_PATH"));
        assertEquals("quench.example-mod.main", ((Element) xml.getElementsByTagName("module").item(0)).getAttribute("name"));
        NodeList entries = xml.getElementsByTagName("entry");
        assertEquals("true", ((Element) entries.item(0)).getAttribute("exclude"));
        assertEquals("/repo/minecraft-server-26.3.jar", ((Element) entries.item(1)).getAttribute("path"));
        Element before = (Element) ((Element) xml.getElementsByTagName("method").item(0)).getElementsByTagName("option").item(0);
        assertEquals("Gradle.BeforeRunTask", before.getAttribute("name"));
        assertEquals("classes downloadAssets", before.getAttribute("tasks"));
        assertEquals("example-mod_Client.xml", IntellijRunConfig.fileName(config.name()));
    }

    @Test
    void hotReloadIsAGradleConfiguration() throws Exception {
        String text = IntellijRunConfig.gradleXml("example-mod Hot Reload", Path.of("/mod"), List.of("reload"), "--continuous");
        Document xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new InputSource(new StringReader(text)));

        Element configuration = (Element) xml.getElementsByTagName("configuration").item(0);
        assertEquals("GradleRunConfiguration", configuration.getAttribute("type"));
        assertEquals("--continuous", option(xml, "scriptParameters"));
        assertEquals("GRADLE", option(xml, "externalSystemIdString"));
        assertEquals(Path.of("/mod").toString(), option(xml, "externalProjectPath"));
        Element taskNames = null;
        NodeList options = xml.getElementsByTagName("option");
        for (int i = 0; i < options.getLength(); i++) {
            if (((Element) options.item(i)).getAttribute("name").equals("taskNames")) {
                taskNames = (Element) options.item(i);
            }
        }
        assertEquals("reload", ((Element) taskNames.getElementsByTagName("option").item(0)).getAttribute("value"));
    }

    private static String option(Document xml, String name) {
        NodeList options = xml.getElementsByTagName("option");
        for (int i = 0; i < options.getLength(); i++) {
            Element option = (Element) options.item(i);
            if (option.getAttribute("name").equals(name)) {
                return option.getAttribute("value");
            }
        }
        throw new AssertionError("No option " + name);
    }

    @Test
    void vsCodeEntriesReplaceTheirOwnAndKeepTheRest(@TempDir Path temp) throws IOException {
        Path launch = temp.resolve(".vscode/launch.json");
        Files.createDirectories(launch.getParent());
        Files.writeString(launch, """
                {
                  // VS Code allows comments
                  "version": "0.2.0",
                  "configurations": [
                    {"type": "java", "name": "Mine", "request": "launch", "mainClass": "a.B"},
                    {"type": "java", "name": "example-mod Client", "request": "launch", "mainClass": "old.Main"}
                  ]
                }
                """);
        VsCodeLaunch.merge(launch, "configurations", "name", "0.2.0",
                List.of(VsCodeLaunch.configuration("example-mod Client", "example-mod", CLIENT, "example-mod: build")));

        JsonObject root = JsonParser.parseString(Files.readString(launch)).getAsJsonObject();
        JsonArray configurations = root.getAsJsonArray("configurations");
        assertEquals("0.2.0", root.get("version").getAsString());
        assertEquals(2, configurations.size());
        assertEquals("Mine", configurations.get(0).getAsJsonObject().get("name").getAsString());
        JsonObject ours = configurations.get(1).getAsJsonObject();
        assertEquals("sh.pustka.quench.launch.QuenchClient", ours.get("mainClass").getAsString());
        assertEquals(CLIENT.jvmArgs().size(), ours.getAsJsonArray("vmArgs").size());
        assertEquals("/repo/minecraft-client-26.3.jar", ours.getAsJsonArray("classPaths").get(0).getAsString());
        assertEquals("example-mod: build", ours.get("preLaunchTask").getAsString());
    }

    @Test
    void vsCodeFilesAreMadeWhenMissing(@TempDir Path temp) throws IOException {
        Path tasks = temp.resolve(".vscode/tasks.json");
        VsCodeLaunch.merge(tasks, "tasks", "label", "2.0.0", List.of(VsCodeLaunch.gradleTask("example-mod: build", List.of(":example-mod:classes"))));

        JsonObject root = JsonParser.parseString(Files.readString(tasks)).getAsJsonObject();
        assertEquals("2.0.0", root.get("version").getAsString());
        JsonObject task = root.getAsJsonArray("tasks").get(0).getAsJsonObject();
        assertEquals("./gradlew", task.get("command").getAsString());
        assertEquals(".\\gradlew.bat", task.getAsJsonObject("windows").get("command").getAsString());
        assertEquals("[\":example-mod:classes\"]", task.getAsJsonArray("args").toString());
    }

    @Test
    void runConfigurationsGoIntoEveryIntellijProject(@TempDir Path temp) throws IOException {
        Path root = temp.resolve("root");
        Path project = root.resolve("example-mod");
        Files.createDirectories(project);
        assertEquals(List.of(root.resolve(".idea")), GenerateIntellijRunsTask.ideaFolders(root, project), "the root's, made if there's none");

        Files.createDirectories(project.resolve(".idea"));
        assertEquals(List.of(project.resolve(".idea")), GenerateIntellijRunsTask.ideaFolders(root, project));

        Files.createDirectories(root.resolve(".idea"));
        assertTrue(GenerateIntellijRunsTask.ideaFolders(root, project).containsAll(List.of(root.resolve(".idea"), project.resolve(".idea"))));
        assertEquals(List.of(root.resolve(".idea")), GenerateIntellijRunsTask.ideaFolders(root, root), "a root project has one");
    }
}
