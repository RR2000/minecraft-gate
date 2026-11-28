package dev.raoulrondinella.minecraftgate;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

/** HTTP client for minecraft-access: base /api/gate/v1, Bearer token, JSON. */
public final class AccessClient {
    private static final Gson GSON = new Gson();
    private final String base;
    private final String token;
    private final Duration timeout;
    private final HttpClient http;

    public AccessClient(String baseUrl, String token, Duration timeout) {
        this.base = baseUrl.replaceAll("/+$", "") + "/api/gate/v1";
        this.token = token;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    public Api.Player player(String name) throws IOException {
        return parse(send("GET", "/players/" + enc(name), null), Api.Player.class);
    }

    public Api.Sync sync(String cursor) throws IOException {
        String q = cursor == null ? "" : "?since=" + enc(cursor);
        return parse(send("GET", "/sync" + q, null), Api.Sync.class);
    }

    public List<Api.Command> commands() throws IOException {
        Api.Commands c = parse(send("GET", "/commands", null), Api.Commands.class);
        return c == null || c.commands() == null ? List.of() : c.commands();
    }

    public void commandResult(String id, boolean ok, String message) throws IOException {
        JsonObject o = new JsonObject();
        o.addProperty("ok", ok);
        o.addProperty("message", message);
        send("POST", "/commands/" + enc(id), o);
    }

    public void worlds(JsonObject body) throws IOException {
        send("POST", "/worlds", body);
    }

    public void events(JsonObject body) throws IOException {
        send("POST", "/events", body);
    }

    private String send(String method, String path, JsonElement body) throws IOException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path))
                .timeout(timeout)
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json");
        if (body != null) {
            b.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<String> r;
        try {
            r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
        if (r.statusCode() / 100 != 2) {
            // the body is never logged (it may contain data): the status code is enough
            throw new IOException(method + " " + path.replaceAll("/players/.*", "/players/<name>") + ": HTTP " + r.statusCode());
        }
        return r.body().isEmpty() ? "{}" : r.body();
    }

    static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static <T> T parse(String json, Class<T> type) throws IOException {
        try {
            return GSON.fromJson(json, type);
        } catch (JsonParseException | IllegalStateException e) {
            throw new IOException("invalid answer", e);
        }
    }
}
