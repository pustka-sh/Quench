package sh.pustka.quench.impl.join;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import sh.pustka.quench.impl.Mods;

/**
 * Whether a game can join a server as it is: its mods for both sides must be exactly the
 * server's, by id and SHA-512, or block and item numbers would differ between the two. A server
 * with no mods for clients is joined as a vanilla server is, whatever the game runs.
 */
final class ModMatch {
    private ModMatch() {
    }

    /**
     * What stops the game joining, for the log and the player, or null if nothing does.
     *
     * @param sha512 a jar's SHA-512, or null if it can't be read
     */
    static String mismatch(Manifest manifest, List<Mods.LoadedMod> loaded, Function<Path, String> sha512) {
        if (manifest.mods().isEmpty()) {
            return null;
        }
        List<String> reasons = new ArrayList<>();
        for (Manifest.Mod wanted : manifest.mods()) {
            Mods.LoadedMod have = loaded.stream().filter(mod -> mod.id().equals(wanted.id())).findFirst().orElse(null);
            if (have == null || !have.environment().equals("*")) {
                reasons.add("the server runs " + wanted.name() + " " + wanted.version() + ", which this game doesn't");
            } else if (wanted.fromFolders()) {
                if (!have.version().equals(wanted.version())) {
                    reasons.add("the server runs " + wanted.name() + " " + wanted.version() + ", and this game " + have.version());
                }
            } else {
                Path jar = have.paths().size() == 1 && Files.isRegularFile(have.paths().getFirst()) ? have.paths().getFirst() : null;
                if (jar == null || !wanted.sha512().equals(sha512.apply(jar))) {
                    reasons.add("this game's " + have.name() + " " + have.version() + " isn't the server's " + wanted.version());
                }
            }
        }
        for (Mods.LoadedMod have : loaded) {
            if (have.environment().equals("*") && manifest.mod(have.id()) == null) {
                reasons.add("this game runs " + have.name() + ", which the server doesn't");
            }
        }
        if (reasons.isEmpty()) {
            return null;
        }
        String first = reasons.getFirst();
        String reason = Character.toUpperCase(first.charAt(0)) + first.substring(1);
        return reasons.size() == 1 ? reason : reason + ", and " + (reasons.size() - 1) + (reasons.size() == 2 ? " other mod differs" : " other mods differ");
    }
}
