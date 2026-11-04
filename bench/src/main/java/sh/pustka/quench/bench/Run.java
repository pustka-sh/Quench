package sh.pustka.quench.bench;

import com.google.gson.JsonObject;

/**
 * One launch of one profile.
 *
 * @param values  what the probe recorded, or null if the run failed
 * @param failure why the run failed, or null if it reached its marker
 */
record Run(String profile, String side, int index, JsonObject values, String failure) {

    boolean succeeded() {
        return failure == null;
    }

    double value(String metric) {
        return values.get(metric).getAsDouble();
    }
}
