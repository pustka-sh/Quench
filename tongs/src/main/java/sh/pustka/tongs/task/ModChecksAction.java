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
 * Runs Tongs' mod checks inside a worker process on the mod's Java. The checks themselves are
 * compiled for that Java, so they're reached by name, never loaded by the Gradle daemon.
 */
public abstract class ModChecksAction implements WorkAction<ModChecksAction.Parameters> {
    static final String CHECKS = "sh.pustka.tongs.worker.ModChecks";

    public interface Parameters extends WorkParameters {
        /** The request, as JSON; see the checks' {@code run} method. */
        Property<String> getRequest();

        /** Where to write what the checks found. */
        RegularFileProperty getResultFile();
    }

    @Override
    public void execute() {
        String result;
        try {
            Class<?> checks = Class.forName(CHECKS, true, ModChecksAction.class.getClassLoader());
            result = (String) checks.getMethod("run", String.class).invoke(null, getParameters().getRequest().get());
        } catch (InvocationTargetException e) {
            throw new GradleException("Tongs couldn't check the mod: " + e.getCause(), e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new GradleException("Tongs' mod checks are missing from its jar", e);
        }
        try {
            Files.writeString(getParameters().getResultFile().get().getAsFile().toPath(), result);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
