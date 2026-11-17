package sh.pustka.quench.bench;

import com.google.gson.JsonObject;

/**
 * One launch of one profile.
 *
 * @param sequence  its place in the session, counting from 1 across every profile, warm-ups included
 * @param startedAt when it launched, as an ISO-8601 instant
 * @param values    what the probe recorded, or null if the run failed
 * @param failure   why the run failed, or null if it reached its marker
 */
record Run(String profile, String side, int index, int sequence, String startedAt, JsonObject values, String failure) {

    boolean succeeded() {
        return failure == null;
    }

    double value(String metric) {
        return values.get(metric).getAsDouble();
    }
}
