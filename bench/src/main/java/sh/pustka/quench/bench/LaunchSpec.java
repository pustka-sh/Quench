package sh.pustka.quench.bench;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.google.gson.Gson;

/** The launch command Tongs' clientLaunchSpec and serverLaunchSpec tasks write. */
record LaunchSpec(String side, String java, List<String> jvmArgs, List<String> classpath, String mainClass,
                  List<String> args, String workingDir) {

    static LaunchSpec read(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            throw new IOException("No launch spec at " + file + "; run the Tongs launch spec tasks first");
        }
        return new Gson().fromJson(Files.readString(file), LaunchSpec.class);
    }

    boolean isClient() {
        return "client".equals(side);
    }
}
