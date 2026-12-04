package dev.raoulrondinella.minecraftgate.runtime;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Pattern;

/** Docker API through the socket-proxy (TCP), unversioned paths like AutoStopper. Only names with the prefix. */
public final class DockerHttp {
    public record Response(int status, String body) {
        public JsonElement json() {
            return JsonParser.parseString(body);
        }
    }

    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9_.-]{0,62}");
    private final String base;
    private final String prefix;
    private final HttpClient http;

    public DockerHttp(String endpoint, String prefix) {
        this.base = endpoint.replaceFirst("^tcp://", "http://").replaceAll("/+$", "");
        this.prefix = prefix;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    /** prefix + name, checked: nothing outside minecraft-*. */
    public String name(String world) throws IOException {
        String n = world.startsWith(prefix) ? world : prefix + world;
        if (!n.startsWith(prefix) || !NAME.matcher(n).matches()) {
            throw new IOException("name not allowed");
        }
        return n;
    }

    public Response send(String method, String path, String json, Duration timeout) throws IOException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).timeout(timeout);
        if (json != null) {
            b.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(json));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        try {
            HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return new Response(r.statusCode(), r.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }

    /** GET with the raw bytes of the answer (container logs: binary frames). */
    public byte[] getBytes(String path, Duration timeout) throws IOException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(base + path)).timeout(timeout).GET().build();
        try {
            HttpResponse<byte[]> r = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (r.statusCode() != 200) {
                throw new StatusException(r.statusCode());
            }
            return r.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }

    /** An answer other than 200 (404: no such container, 403: not allowed by the socket-proxy). */
    public static final class StatusException extends IOException {
        private static final long serialVersionUID = 1L;
        private final int status;

        public StatusException(int status) {
            super("HTTP " + status);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    public Response ok(Response r, String what) throws IOException {
        if (r.status() / 100 != 2 && r.status() != 304) {
            throw new IOException(what + ": HTTP " + r.status() + " " + message(r));
        }
        return r;
    }

    private static String message(Response r) {
        try {
            return r.json().getAsJsonObject().get("message").getAsString();
        } catch (RuntimeException e) {
            return "";
        }
    }

    public static String q(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
