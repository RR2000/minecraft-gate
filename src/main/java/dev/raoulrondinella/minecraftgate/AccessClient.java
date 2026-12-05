package dev.raoulrondinella.minecraftgate;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** HTTP client for minecraft-access: base /api/plugin on the internal port, Bearer token, JSON. */
public final class AccessClient {
    private static final Gson GSON = new Gson();
    private static final Pattern URL = Pattern.compile("^(https?)://([^/:]+)(:[0-9]+)?(/.*)?$");
    private final String scheme;
    private final String host;
    private final String port;
    private final String path;
    private final String token;
    private final Duration timeout;
    private final HttpClient http;

    public AccessClient(String baseUrl, String token, Duration timeout) {
        Matcher m = URL.matcher(baseUrl.replaceAll("/+$", ""));
        if (!m.matches()) {
            throw new IllegalArgumentException("MC_ACCESS_URL is not an http(s) URL");
        }
        this.scheme = m.group(1);
        this.host = m.group(2);
        this.port = m.group(3) == null ? "" : m.group(3);
        this.path = (m.group(4) == null ? "" : m.group(4)) + "/api/plugin";
        this.token = token;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    /**
     * Docker service names like "minecraft_web" are not valid host names for java.net.URI (underscore), so such a
     * host is resolved here and the request goes to its address. The app checks port, source and token, not Host.
     */
    private URI uri(String rest) throws IOException {
        String h = host;
        if (h.indexOf('_') >= 0) {
            InetAddress a = InetAddress.getByName(h);
            h = a instanceof Inet6Address ? "[" + a.getHostAddress() + "]" : a.getHostAddress();
        }
        try {
            return new URI(scheme + "://" + h + port + path + rest);
        } catch (URISyntaxException e) {
            throw new IOException("invalid URL", e);
        }
    }

    public Api.Names names(long after) throws IOException {
        Api.Names n = parse(send("GET", "/names?after=" + after, null), Api.Names.class);
        if (n == null || n.names() == null) {
            throw new IOException("invalid answer");
        }
        return n;
    }

    public List<Api.Command> commands() throws IOException {
        Api.Commands c = parse(send("GET", "/commands", null), Api.Commands.class);
        return c == null || c.commands() == null ? List.of() : c.commands();
    }

    /** result: done | failed; message at most 500 characters, shown in the panel. */
    public void commandResult(long id, boolean ok, String message) throws IOException {
        JsonObject o = new JsonObject();
        o.addProperty("result", ok ? "done" : "failed");
        if (message != null) {
            o.addProperty("message", message.length() > 500 ? message.substring(0, 500) : message);
        }
        send("POST", "/commands/" + id, o);
    }

    public void status(JsonObject body) throws IOException {
        send("POST", "/status", body);
    }

    /** Console lines (POST /console): {"lines": [...]}, at most 500. */
    public void console(JsonObject body) throws IOException {
        send("POST", "/console", body);
    }

    /** The short code of a Bedrock player (POST /link-codes): {"code", "token"} to keep it, {"code", "drop": true}. */
    public void linkCode(JsonObject body) throws IOException {
        send("POST", "/link-codes", body);
    }

    public void refused(JsonObject body) throws IOException {
        send("POST", "/refused", body);
    }

    private String send(String method, String path, JsonElement body) throws IOException {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri(path))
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
            int q = path.indexOf('?');
            throw new IOException(method + " " + (q < 0 ? path : path.substring(0, q)) + ": HTTP " + r.statusCode());
        }
        return r.body().isEmpty() ? "{}" : r.body();
    }

    private static <T> T parse(String json, Class<T> type) throws IOException {
        try {
            return GSON.fromJson(json, type);
        } catch (JsonParseException | IllegalStateException e) {
            throw new IOException("invalid answer", e);
        }
    }
}
