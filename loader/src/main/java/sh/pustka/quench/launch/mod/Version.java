package sh.pustka.quench.launch.mod;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A mod, loader or game version such as {@code 1.4.2}, {@code 26.3} or {@code 0.1.0-SNAPSHOT}.
 * Numbers compare one by one, missing ones counting as 0, and a pre-release
 * ({@code -SNAPSHOT}, {@code -beta.2}) sorts before its release, as in Semantic Versioning.
 * Build metadata after {@code +} is ignored.
 */
public record Version(List<Integer> numbers, String preRelease, String text) implements Comparable<Version> {
    private static final Pattern FORMAT = Pattern.compile("(\\d+(?:\\.\\d+)*)(?:-([0-9A-Za-z.-]+))?(?:\\+[0-9A-Za-z.-]+)?");

    /** Parses a version, or returns null if it isn't one. */
    public static Version parse(String text) {
        Matcher matcher = FORMAT.matcher(text.trim());
        if (!matcher.matches()) {
            return null;
        }
        List<Integer> numbers = new ArrayList<>();
        for (String part : matcher.group(1).split("\\.")) {
            try {
                numbers.add(Integer.parseInt(part));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return new Version(List.copyOf(numbers), matcher.group(2), text.trim());
    }

    public int number(int index) {
        return index < numbers.size() ? numbers.get(index) : 0;
    }

    @Override
    public int compareTo(Version other) {
        for (int i = 0; i < Math.max(numbers.size(), other.numbers.size()); i++) {
            int diff = Integer.compare(number(i), other.number(i));
            if (diff != 0) {
                return diff;
            }
        }
        if (preRelease == null || other.preRelease == null) {
            return preRelease == null ? (other.preRelease == null ? 0 : 1) : -1;
        }
        return comparePreRelease(preRelease, other.preRelease);
    }

    /** Dot-separated parts: numbers compare numerically and sort before words, as in Semantic Versioning. */
    private static int comparePreRelease(String a, String b) {
        String[] left = a.split("\\.");
        String[] right = b.split("\\.");
        for (int i = 0; i < Math.min(left.length, right.length); i++) {
            boolean leftNumber = left[i].chars().allMatch(Character::isDigit);
            boolean rightNumber = right[i].chars().allMatch(Character::isDigit);
            int diff;
            if (leftNumber && rightNumber) {
                diff = Long.compare(Long.parseLong(left[i]), Long.parseLong(right[i]));
            } else if (leftNumber != rightNumber) {
                diff = leftNumber ? -1 : 1;
            } else {
                diff = left[i].compareTo(right[i]);
            }
            if (diff != 0) {
                return diff;
            }
        }
        return Integer.compare(left.length, right.length);
    }

    @Override
    public String toString() {
        return text;
    }
}
