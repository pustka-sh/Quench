package net.minecraft.nbt;

import com.mojang.serialization.Dynamic;

/** Like vanilla's, reads the data version saved data is stamped with. */
public final class NbtUtils {
    private NbtUtils() {
    }

    public static int getDataVersion(Dynamic<?> data) {
        return getDataVersion(data, -1);
    }

    public static int getDataVersion(Dynamic<?> data, int fallback) {
        return data.get("DataVersion").asInt(fallback);
    }
}
