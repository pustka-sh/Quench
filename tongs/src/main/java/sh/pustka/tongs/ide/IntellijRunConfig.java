package sh.pustka.tongs.ide;

import java.nio.file.Path;
import java.util.List;

/**
 * An IntelliJ IDEA "Application" run configuration, as IntelliJ keeps it in
 * {@code .idea/runConfigurations}. It takes its classpath from the project's Gradle module, as
 * IntelliJ imported it, so IntelliJ's debugger and HotSwap work as for any application; the rest
 * of the command comes from Tongs' launch spec.
 *
 * @param name               the name shown in IntelliJ's run menu
 * @param module             the IntelliJ module whose classpath it uses, such as {@code quench.example-mod.main}
 * @param gradleProject      the Gradle project's folder, where the tasks to run first are
 * @param tasksBefore        Gradle tasks to run before each launch, such as {@code classes}
 * @param excludedClasspath  jars to take off the module's classpath
 * @param addedClasspath     jars to add to it
 */
public record IntellijRunConfig(String name, String module, LaunchSpec spec, Path gradleProject, List<String> tasksBefore,
                                List<String> excludedClasspath, List<String> addedClasspath) {

    /** The file IntelliJ reads this configuration from. */
    public static String fileName(String name) {
        return name.replaceAll("[^A-Za-z0-9_-]", "_") + ".xml";
    }

    public String toXml() {
        StringBuilder xml = new StringBuilder();
        xml.append("<!-- Written by Tongs from build/tongs/ide/").append(spec.side()).append(".json; it's made again each Gradle import -->\n");
        xml.append("<component name=\"ProjectRunConfigurationManager\">\n");
        xml.append("  <configuration default=\"false\" name=\"").append(escape(name)).append("\" type=\"Application\" factoryName=\"Application\">\n");
        option(xml, "ALTERNATIVE_JRE_PATH", spec.javaHome().toString());
        option(xml, "ALTERNATIVE_JRE_PATH_ENABLED", "true");
        option(xml, "MAIN_CLASS_NAME", spec.mainClass());
        xml.append("    <module name=\"").append(escape(module)).append("\" />\n");
        option(xml, "PROGRAM_PARAMETERS", join(spec.args()));
        option(xml, "VM_PARAMETERS", join(spec.jvmArgs()));
        option(xml, "WORKING_DIRECTORY", spec.workingDir().toString());
        // Minecraft's classpath is longer than Windows allows on a command line
        xml.append("    <shortenClasspath name=\"ARGS_FILE\" />\n");
        if (!excludedClasspath.isEmpty() || !addedClasspath.isEmpty()) {
            xml.append("    <classpathModifications>\n");
            for (String path : excludedClasspath) {
                xml.append("      <entry exclude=\"true\" path=\"").append(escape(path)).append("\" />\n");
            }
            for (String path : addedClasspath) {
                xml.append("      <entry path=\"").append(escape(path)).append("\" />\n");
            }
            xml.append("    </classpathModifications>\n");
        }
        xml.append("    <method v=\"2\">\n");
        if (!tasksBefore.isEmpty()) {
            xml.append("      <option name=\"Gradle.BeforeRunTask\" enabled=\"true\" tasks=\"").append(escape(String.join(" ", tasksBefore)))
                    .append("\" externalProjectPath=\"").append(escape(gradleProject.toString())).append("\" vmOptions=\"\" scriptParameters=\"\" />\n");
        }
        xml.append("    </method>\n");
        xml.append("  </configuration>\n");
        xml.append("</component>\n");
        return xml.toString();
    }

    /**
     * An IntelliJ "Gradle" run configuration, in the shape IntelliJ writes them: runs Gradle
     * tasks of one project, such as {@code reload} with {@code --continuous}.
     */
    public static String gradleXml(String name, Path gradleProject, List<String> tasks, String arguments) {
        StringBuilder xml = new StringBuilder();
        xml.append("<!-- Written by Tongs; it's made again each Gradle import -->\n");
        xml.append("<component name=\"ProjectRunConfigurationManager\">\n");
        xml.append("  <configuration default=\"false\" name=\"").append(escape(name)).append("\" type=\"GradleRunConfiguration\" factoryName=\"Gradle\">\n");
        xml.append("    <ExternalSystemSettings>\n");
        xml.append("      <option name=\"executionName\" />\n");
        option(xml, "externalProjectPath", gradleProject.toString(), "      ");
        option(xml, "externalSystemIdString", "GRADLE", "      ");
        option(xml, "scriptParameters", arguments, "      ");
        xml.append("      <option name=\"taskDescriptions\">\n        <list />\n      </option>\n");
        xml.append("      <option name=\"taskNames\">\n        <list>\n");
        for (String task : tasks) {
            xml.append("          <option value=\"").append(escape(task)).append("\" />\n");
        }
        xml.append("        </list>\n      </option>\n");
        option(xml, "vmOptions", "", "      ");
        xml.append("    </ExternalSystemSettings>\n");
        xml.append("    <ExternalSystemReattachDebugProcess>true</ExternalSystemReattachDebugProcess>\n");
        xml.append("    <DebugAllEnabled>false</DebugAllEnabled>\n");
        xml.append("    <method v=\"2\" />\n");
        xml.append("  </configuration>\n");
        xml.append("</component>\n");
        return xml.toString();
    }

    private static void option(StringBuilder xml, String name, String value, String indent) {
        xml.append(indent).append("<option name=\"").append(name).append("\" value=\"").append(escape(value)).append("\" />\n");
    }

    private static void option(StringBuilder xml, String name, String value) {
        xml.append("    <option name=\"").append(name).append("\" value=\"").append(escape(value)).append("\" />\n");
    }

    /**
     * Arguments as one line, the way IntelliJ splits them again: separated by spaces, with an
     * argument that holds a space or a quote put in quotes, its quotes escaped.
     */
    static String join(List<String> arguments) {
        StringBuilder line = new StringBuilder();
        for (String argument : arguments) {
            if (!line.isEmpty()) {
                line.append(' ');
            }
            if (argument.isEmpty() || argument.contains(" ") || argument.contains("\t") || argument.contains("\"")) {
                line.append('"').append(argument.replace("\"", "\\\"")).append('"');
            } else {
                line.append(argument);
            }
        }
        return line.toString();
    }

    static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
