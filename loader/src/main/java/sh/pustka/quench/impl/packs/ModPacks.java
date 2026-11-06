package sh.pustka.quench.impl.packs;

import java.io.IOException;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.zip.ZipFile;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.FilePackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.BuiltInPackSource;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackCompatibility;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.repository.RepositorySource;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.world.flag.FeatureFlagSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.impl.Mods;

/**
 * Mods' assets and data, as built-in packs. A mod with an {@code assets} folder is a resource
 * pack, and one with a {@code data} folder is a data pack, from its jar, or in development from
 * its resources folder. Quench's own pack comes first, for its placeholders' textures.
 *
 * <p>They're always on, and they sit just above vanilla's pack in the order mods load, so
 * resource packs and a world's own data packs can still override what they add. A mod's pack is
 * named {@code mod/<id>}, which is how {@code /datapack list} and the pack screens show it.
 */
public final class ModPacks {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    /** Shown after a pack's name, the way vanilla marks built-in and world packs. */
    private static final PackSource MOD = PackSource.create(
            title -> Component.translatable("pack.nameAndSource", title, Component.literal("mod")).withStyle(ChatFormatting.GRAY), true);
    /** Like vanilla's own pack: always on, at the bottom, and can't be moved. */
    private static final PackSelectionConfig SELECTION = new PackSelectionConfig(true, Pack.Position.BOTTOM, true);
    /** A file that's always in Quench's own resources, to find where they are. */
    private static final String QUENCH_MARKER = "assets/quench/lang/en_us.json";
    /** Whether a jar or folder has an assets or data folder, by path and folder. */
    private static final Map<String, Boolean> HOLDS = new ConcurrentHashMap<>();

    private ModPacks() {
    }

    /**
     * Called by the patched {@code PackRepository} constructor with its sources. A repository of
     * resource packs or data packs, which has vanilla's built-in source, gets one for mods too.
     */
    public static RepositorySource[] withMods(RepositorySource[] sources) {
        PackType type = null;
        for (RepositorySource source : sources) {
            if (source instanceof ServerPacksSource) {
                type = PackType.SERVER_DATA;
                break;
            }
            if (source instanceof BuiltInPackSource) {
                // The client's resource packs; ClientPackSource itself only exists on the client
                type = PackType.CLIENT_RESOURCES;
            }
        }
        if (type == null) {
            return sources;
        }
        RepositorySource[] withMods = Arrays.copyOf(sources, sources.length + 1);
        withMods[sources.length] = new ModPackSource(type);
        return withMods;
    }

    /** Quench's and each mod's pack of one type. */
    private record ModPackSource(PackType type) implements RepositorySource {
        @Override
        public void loadPacks(Consumer<Pack> packs) {
            Path quench = quenchResources();
            if (quench != null) {
                add(packs, "quench", "Quench", List.of(quench), "Quench's own " + (type == PackType.CLIENT_RESOURCES ? "resources" : "data"));
            }
            for (Mods.LoadedMod mod : Mods.all()) {
                add(packs, "mod/" + mod.id(), mod.name(), mod.paths(), mod.name() + " " + mod.version());
            }
        }

        private void add(Consumer<Pack> packs, String id, String title, List<Path> paths, String description) {
            Path root = paths.stream().filter(path -> holds(path, type.getDirectory())).findFirst().orElse(null);
            if (root == null) {
                return;
            }
            Pack.ResourcesSupplier resources = Files.isDirectory(root)
                    ? new PathPackResources.PathResourcesSupplier(root)
                    : new FilePackResources.FileResourcesSupplier(root);
            // Mods have no pack.mcmeta, so their metadata is made up here: for this version, no features
            PackLocationInfo location = new PackLocationInfo(id, Component.literal(title), MOD, Optional.empty());
            Pack.Metadata metadata = new Pack.Metadata(Component.literal(description), PackCompatibility.COMPATIBLE, FeatureFlagSet.of(), List.of());
            packs.accept(new Pack(location, resources, metadata, SELECTION));
        }
    }

    /** Whether a mod's jar or folder has a top-level folder, such as {@code assets}. */
    private static boolean holds(Path path, String folder) {
        return HOLDS.computeIfAbsent(path + "!" + folder, key -> {
            if (Files.isDirectory(path)) {
                return Files.isDirectory(path.resolve(folder));
            }
            if (!Files.isRegularFile(path)) {
                return false;
            }
            try (ZipFile jar = new ZipFile(path.toFile())) {
                return jar.stream().anyMatch(entry -> entry.getName().startsWith(folder + "/"));
            } catch (IOException e) {
                LOGGER.warn("Couldn't read {} to look for its {}", path, folder, e);
                return false;
            }
        });
    }

    /** The jar or folder Quench's own resources are in, or null if they can't be found. */
    private static Path quenchResources() {
        URL marker = ModPacks.class.getClassLoader().getResource(QUENCH_MARKER);
        if (marker == null) {
            return null;
        }
        try {
            if (marker.getProtocol().equals("jar")) {
                return Path.of(((JarURLConnection) marker.openConnection()).getJarFileURL().toURI());
            }
            // assets/quench/lang/en_us.json, four levels below the root
            return Path.of(marker.toURI()).getParent().getParent().getParent().getParent();
        } catch (IOException | URISyntaxException | RuntimeException e) {
            LOGGER.warn("Couldn't find Quench's own resources at {}", marker, e);
            return null;
        }
    }
}
