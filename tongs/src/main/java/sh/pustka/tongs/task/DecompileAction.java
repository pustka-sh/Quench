package sh.pustka.tongs.task;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;

import org.gradle.api.GradleException;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.workers.WorkAction;
import org.gradle.workers.WorkParameters;

/**
 * Decompiles Minecraft inside a worker process with Vineflower on its classpath. The decompiler
 * code lives in Tongs' worker classes, reached by name, since the Gradle daemon has no Vineflower.
 */
public abstract class DecompileAction implements WorkAction<DecompileAction.Parameters> {
    static final String DECOMPILER = "sh.pustka.tongs.worker.Decompiler";

    public interface Parameters extends WorkParameters {
        /** The request, as JSON; see the decompiler's {@code run} method. */
        Property<String> getRequest();

        /** Where to write what the decompiler reported. */
        RegularFileProperty getResultFile();
    }

    @Override
    public void execute() {
        String result;
        try {
            Class<?> decompiler = Class.forName(DECOMPILER, true, DecompileAction.class.getClassLoader());
            result = (String) decompiler.getMethod("run", String.class).invoke(null, getParameters().getRequest().get());
        } catch (InvocationTargetException e) {
            throw new GradleException("Decompiling Minecraft failed: " + e.getCause(), e.getCause());
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new GradleException("Tongs couldn't start its decompiler", e);
        }
        try {
            Files.writeString(getParameters().getResultFile().get().getAsFile().toPath(), result);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
