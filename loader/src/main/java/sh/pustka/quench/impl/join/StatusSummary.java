package sh.pustka.quench.impl.join;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Supplier;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;

/**
 * A Quench server's summary in its status response, the JSON the server list reads:
 * {@code "quench": {"version": "0.1.0", "mods": 3, "size": 2200000, "manifest": "<fingerprint>"}}.
 * Vanilla clients ignore the field. The full manifest is too big for a status response, which is
 * capped at 32,767 characters with the server icon, so it comes once a player joins.
 *
 * <p>{@code ServerStatus}'s codec is wrapped as it's made: on a server it adds the summary, and on
 * a client it reads one back and keeps it with the decoded status until the pinger takes it.
 *
 * @param fingerprint the manifest's, as {@link Hashes#fingerprint} gives it
 */
public record StatusSummary(String quench, int mods, long size, String fingerprint) {
    static final String FIELD = "quench";
    /** Statuses read but not yet taken: a ping that failed half-way leaves one behind, so it's capped. */
    private static final int MAX_WAITING = 64;
    private static final Map<Object, StatusSummary> RECEIVED = Collections.synchronizedMap(new IdentityHashMap<>());
    /** The summary this game's server adds, or null for none; set as its manifest is ready. */
    static volatile Supplier<StatusSummary> server = () -> null;

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("version", quench);
        json.addProperty("mods", mods);
        json.addProperty("size", size);
        json.addProperty("manifest", fingerprint);
        return json;
    }

    /** The summary in a status response's field, or null if it isn't one. */
    static StatusSummary fromJson(JsonElement element) {
        if (element == null || !element.isJsonObject()) {
            return null;
        }
        JsonObject json = element.getAsJsonObject();
        try {
            String quench = json.get("version").getAsString();
            int mods = json.get("mods").getAsInt();
            long size = json.get("size").getAsLong();
            String fingerprint = json.get("manifest").getAsString();
            return mods < 0 || size < 0 || !fingerprint.matches("[0-9a-f]{32}") ? null : new StatusSummary(quench, mods, size, fingerprint);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Called with {@code ServerStatus}'s codec as it's made; the codec it gives back is the one Minecraft keeps. */
    public static <A> Codec<A> wrap(Codec<A> codec) {
        return new Codec<>() {
            @Override
            public <T> DataResult<T> encode(A input, DynamicOps<T> ops, T prefix) {
                DataResult<T> result = codec.encode(input, ops, prefix);
                StatusSummary summary = server.get();
                if (summary == null) {
                    return result;
                }
                return result.flatMap(map -> ops.mergeToMap(map, ops.createString(FIELD), JsonOps.INSTANCE.convertTo(ops, summary.toJson())));
            }

            @Override
            public <T> DataResult<Pair<A, T>> decode(DynamicOps<T> ops, T input) {
                DataResult<Pair<A, T>> result = codec.decode(ops, input);
                result.result().ifPresent(pair -> ops.get(input, FIELD).result().ifPresent(value -> {
                    StatusSummary summary = fromJson(ops.convertTo(JsonOps.INSTANCE, value));
                    if (summary != null) {
                        synchronized (RECEIVED) {
                            if (RECEIVED.size() >= MAX_WAITING) {
                                RECEIVED.clear();
                            }
                            RECEIVED.put(pair.getFirst(), summary);
                        }
                    }
                }));
                return result;
            }

            @Override
            public String toString() {
                return "Quench status summary[" + codec + "]";
            }
        };
    }

    /** The summary read along with this decoded status, or null for a server that sent none. */
    static StatusSummary take(Object status) {
        return RECEIVED.remove(status);
    }
}
