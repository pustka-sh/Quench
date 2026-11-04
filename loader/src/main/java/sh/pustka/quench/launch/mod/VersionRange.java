package sh.pustka.quench.launch.mod;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Which versions a dependency accepts, as written in {@code quench.mod.json}:
 * <ul>
 *   <li>{@code *}: any version</li>
 *   <li>{@code 1.4.2}: exactly that version</li>
 *   <li>{@code 26.1.x}, {@code 1.x}, {@code 26.*}: any version starting with those numbers, pre-releases included</li>
 *   <li>{@code >=0.1.0}, {@code >}, {@code <=}, {@code <}, {@code =}: compared as {@link Version}s, so
 *       {@code 0.1.0-SNAPSHOT} is below {@code >=0.1.0}</li>
 *   <li>{@code ^1.2.0}: same major version, at least 1.2.0; {@code ~1.2.0}: same minor version</li>
 *   <li>Constraints separated by spaces must all match; alternatives separated by {@code ||} need one</li>
 * </ul>
 */
public final class VersionRange {
    private final String text;
    private final List<List<Predicate<Version>>> alternatives;

    private VersionRange(String text, List<List<Predicate<Version>>> alternatives) {
        this.text = text;
        this.alternatives = alternatives;
    }

    /** Parses a range, or returns null if it isn't one. */
    public static VersionRange parse(String text) {
        List<List<Predicate<Version>>> alternatives = new ArrayList<>();
        for (String alternative : text.split("\\|\\|")) {
            List<Predicate<Version>> constraints = new ArrayList<>();
            for (String constraint : alternative.trim().split("\\s+")) {
                if (constraint.isEmpty()) {
                    continue;
                }
                Predicate<Version> parsed = constraint(constraint);
                if (parsed == null) {
                    return null;
                }
                constraints.add(parsed);
            }
            if (constraints.isEmpty()) {
                return null;
            }
            alternatives.add(constraints);
        }
        return new VersionRange(text.trim(), alternatives);
    }

    public boolean contains(Version version) {
        for (List<Predicate<Version>> constraints : alternatives) {
            if (constraints.stream().allMatch(constraint -> constraint.test(version))) {
                return true;
            }
        }
        return false;
    }

    @Override
    public String toString() {
        return text;
    }

    private static Predicate<Version> constraint(String text) {
        if (text.equals("*")) {
            return version -> true;
        }
        for (String operator : List.of(">=", "<=", ">", "<", "=", "^", "~")) {
            if (text.startsWith(operator)) {
                Version bound = Version.parse(text.substring(operator.length()));
                if (bound == null) {
                    return null;
                }
                return switch (operator) {
                    case ">=" -> version -> version.compareTo(bound) >= 0;
                    case "<=" -> version -> version.compareTo(bound) <= 0;
                    case ">" -> version -> version.compareTo(bound) > 0;
                    case "<" -> version -> version.compareTo(bound) < 0;
                    case "=" -> version -> version.compareTo(bound) == 0;
                    case "^" -> version -> version.compareTo(bound) >= 0 && version.number(0) == bound.number(0);
                    default -> version -> version.compareTo(bound) >= 0
                            && version.number(0) == bound.number(0) && version.number(1) == bound.number(1);
                };
            }
        }
        if (text.endsWith(".x") || text.endsWith(".*") || text.endsWith(".X")) {
            Version prefix = Version.parse(text.substring(0, text.length() - 2));
            if (prefix == null || prefix.preRelease() != null) {
                return null;
            }
            return version -> {
                for (int i = 0; i < prefix.numbers().size(); i++) {
                    if (version.number(i) != prefix.number(i)) {
                        return false;
                    }
                }
                return true;
            };
        }
        Version exact = Version.parse(text);
        return exact == null ? null : version -> version.compareTo(exact) == 0;
    }
}
