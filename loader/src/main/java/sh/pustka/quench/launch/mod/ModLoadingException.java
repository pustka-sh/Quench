package sh.pustka.quench.launch.mod;

import java.util.List;

/** Everything wrong with the installed mods, listed together so a player can fix them all at once. */
public final class ModLoadingException extends Exception {
    private final List<String> problems;

    public ModLoadingException(List<String> problems) {
        super(describe(problems));
        this.problems = List.copyOf(problems);
    }

    public List<String> problems() {
        return problems;
    }

    private static String describe(List<String> problems) {
        StringBuilder message = new StringBuilder(problems.size() == 1
                ? "Quench can't start because of a problem with your mods:"
                : "Quench can't start because of " + problems.size() + " problems with your mods:");
        problems.forEach(problem -> message.append("\n  - ").append(problem));
        return message.toString();
    }
}
