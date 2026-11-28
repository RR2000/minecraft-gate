package dev.raoulrondinella.minecraftgate;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Refused logins for the app's panel (POST /refused on every round): denied joins, wrong passwords, bursts. The app
 * turns the address into a keyed fingerprint at once and detects bursts itself. At most 500 in memory: if the app
 * stays down for long the oldest are lost. Addresses only go to the app, never to the logs.
 */
final class SecurityEvents {
    private static final int MAX = 500;
    private final ConcurrentLinkedDeque<JsonObject> queue = new ConcurrentLinkedDeque<>();

    /**
     * reason: reserved, suspended, premium_name_offline, offline_name_premium, waiting_room_full, too_many_links,
     * too_many_attempts, wrong_password.
     */
    void add(String reason, String name, String ip) {
        JsonObject e = new JsonObject();
        if (name != null) {
            e.addProperty("name", name);
        }
        e.addProperty("reason", reason);
        if (ip != null) {
            e.addProperty("ip", ip);
        }
        queue.addLast(e);
        while (queue.size() > MAX) {
            queue.pollFirst();
        }
    }

    void flush(AccessClient client) throws IOException {
        while (!queue.isEmpty()) {
            JsonArray batch = new JsonArray();
            for (int i = 0; i < 200 && !queue.isEmpty(); i++) {
                batch.add(queue.pollFirst());
            }
            JsonObject body = new JsonObject();
            body.add("attempts", batch);
            try {
                client.refused(body);
            } catch (IOException e) {
                for (int i = batch.size() - 1; i >= 0; i--) {
                    queue.addFirst(batch.get(i).getAsJsonObject());
                }
                throw e;
            }
        }
    }
}
