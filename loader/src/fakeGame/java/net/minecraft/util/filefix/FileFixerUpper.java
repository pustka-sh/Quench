package net.minecraft.util.filefix;

import java.nio.file.Path;
import java.util.List;

import com.mojang.datafixers.DataFixer;
import com.mojang.datafixers.DataFixerBuilder;
import com.mojang.serialization.Dynamic;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.util.worldupdate.UpgradeProgress;
import net.minecraft.world.level.storage.LevelStorageSource;

/**
 * Vanilla's file fixer as Minecraft 26.3 has it, minus the file moving: its fixes note which file
 * fixer ran them, by the newest fix it knows. Like vanilla's, {@code fix} runs on every world
 * opened and upgrades the level data with this fixer's data fixer, whether or not it moves files.
 */
public class FileFixerUpper {
    private final DataFixerBuilder.Result dataFixer;
    private final List<?> fileFixes;
    private final int latestFileFixerVersion;

    public FileFixerUpper(DataFixerBuilder.Result dataFixer, List<?> fileFixes, int latestFileFixerVersion) {
        this.dataFixer = dataFixer;
        this.fileFixes = List.copyOf(fileFixes);
        this.latestFileFixerVersion = latestFileFixerVersion;
    }

    public static int worldVersionToFileFixerVersion(int version) {
        return version < 4772 ? 0 : version;
    }

    public boolean requiresFileFixing(int version) {
        return worldVersionToFileFixerVersion(version) < this.latestFileFixerVersion;
    }

    public Dynamic<?> fix(LevelStorageSource.LevelStorageAccess access, Dynamic<?> data, UpgradeProgress progress) throws FileFixException {
        return this.fix(access, data, progress, SharedConstants.getCurrentVersion().dataVersion().version());
    }

    /** Like vanilla's: fixes the world's files if its version needs it, then upgrades its level data with this fixer's data fixer. */
    public Dynamic<?> fix(LevelStorageSource.LevelStorageAccess access, Dynamic<?> data, UpgradeProgress progress, int toVersion) throws FileFixException {
        int version = NbtUtils.getDataVersion(data);
        if (this.requiresFileFixing(version)) {
            // Vanilla moves the world's files around here and reads its level data again
            System.setProperty("fake.fileFixer.fixedBy", Integer.toString(this.latestFileFixerVersion));
        }
        return upgrade(this.dataFixer.fixer(), data, version);
    }

    private static <T> Dynamic<T> upgrade(DataFixer fixer, Dynamic<T> data, int version) {
        return fixer.update(() -> "fake", data, version, SharedConstants.getCurrentVersion().dataVersion().version());
    }

    public void applyFileFixers(UpgradeProgress progress, int fromVersion, int toVersion, Path world) {
        System.setProperty("fake.fileFixer.appliedBy", Integer.toString(this.latestFileFixerVersion));
    }

    public static class Builder {
        private final int currentVersion;
        private int latestFileFixerVersion;

        public Builder(int currentVersion) {
            this.currentVersion = currentVersion;
        }

        /** Vanilla's takes a file fix made from a schema; the fake takes only its version. */
        public void addFixer(int version) {
            if (version > this.currentVersion) {
                throw new IllegalArgumentException("Tried to add too recent file fix for version: " + version);
            }
            this.latestFileFixerVersion = Math.max(this.latestFileFixerVersion, version);
        }

        public FileFixerUpper build(DataFixerBuilder.Result dataFixer) {
            return new FileFixerUpper(dataFixer, List.of(), this.latestFileFixerVersion);
        }
    }
}
