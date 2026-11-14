package sh.pustka.tongs.worker;

import java.util.ArrayList;
import java.util.List;

/** What the checks found: errors stop the build, warnings are only shown. */
final class Report {
    final List<String> errors = new ArrayList<>();
    final List<String> warnings = new ArrayList<>();

    void error(String message) {
        errors.add(message);
    }

    void warn(String message) {
        warnings.add(message);
    }
}
