package dev.raoulrondinella.minecraftgate;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.time.Instant;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Denied attempts, wrong passwords and bursts, for the app's panel (POST /events on every sync round).
 * At most 500 events in memory: if the app stays down for long the oldest are lost.
 */
final class SecurityEvents {
    private static final int MAX = 500;
    private final ConcurrentLinkedDeque<JsonObject> queue = new ConcurrentLinkedDeque<>();

    /** type: denied | burst | wrong_password. reason: reserved, banned, wait_limit, link_limit, kind_mismatch, premium_conflict */
    void add(String type, String reason, String name, String net) {
        JsonObject e = new JsonObject();
        e.addProperty("at", Instant.now().toString());
        e.addProperty("type", type);
        if (reason != null) {
            e.addProperty("reason", reason);
        }
        if (name != null) {
            e.addProperty("name", name);
        }
        if (net != null) {
            e.addProperty("net", net);
        }
        queue.addLast(e);
        while (queue.size() > MAX) {
            queue.pollFirst();
        }
    }

    void flush(AccessClient client) throws IOException {
        if (queue.isEmpty()) {
            return;
        }
        JsonArray batch = new JsonArray();
        for (int i = 0; i < 100 && !queue.isEmpty(); i++) {
            batch.add(queue.pollFirst());
        }
        JsonObject body = new JsonObject();
        body.add("events", batch);
        try {
            client.events(body);
        } catch (IOException e) {
            for (int i = batch.size() - 1; i >= 0; i--) {
                queue.addFirst(batch.get(i).getAsJsonObject());
            }
            throw e;
        }
    }
}
