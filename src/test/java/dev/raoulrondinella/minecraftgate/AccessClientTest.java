package dev.raoulrondinella.minecraftgate;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** The minecraft-access plugin API (examples from its README) against a fake server. */
class AccessClientTest {
    HttpServer http;
    final List<String> seen = new CopyOnWriteArrayList<>();
    AccessClient client;

    @BeforeEach
    void start() throws IOException {
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/", ex -> {
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add(ex.getRequestMethod() + " " + ex.getRequestURI() + " " + body);
            String path = ex.getRequestURI().getPath();
            String out;
            int code = 200;
            if (!"Bearer secret".equals(auth)) {
                code = 404;
                out = "";
            } else if (path.equals("/api/plugin/names")) {
                out = """
                        {"version": 57, "more": false, "names": [
                          {"name": "Friend_1", "premium": false, "uuid": "1b9c0000-0000-3000-8000-000000000000",
                           "status": "active", "active": true, "operator": false,
                           "password": "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy", "version": 57,
                           "librelogin": {"algo": "BCrypt-2A", "salt": "N9qo8uLOickgx2ZMRZoMye",
                                          "hash": "10$IjZAgcfl7p92ldGxad68LJZdL17lhWy"}},
                          {"name": ".Friend_1", "premium": true, "uuid": "00000000-0000-0000-0009-01234567890a",
                           "status": "active", "active": true, "operator": false, "password": null, "version": 56,
                           "librelogin": null, "bedrock_id": "00000000-0000-0000-0009-01234567890a",
                           "linked": {"name": "Friend_1", "uuid": "1b9c0000-0000-3000-8000-000000000000"}}]}""";
            } else if (path.equals("/api/plugin/commands")) {
                out = """
                        {"commands": [{"id": 12, "kind": "lobby", "args": {"name": "Friend_1"},
                                       "created_at": "2026-11-28T18:00:00+00:00"}]}""";
            } else {
                out = "{\"ok\": true}";
            }
            byte[] b = out.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(code, b.length == 0 ? -1 : b.length);
            if (b.length > 0) {
                ex.getResponseBody().write(b);
            }
            ex.close();
        });
        http.start();
        client = new AccessClient("http://127.0.0.1:" + http.getAddress().getPort() + "/", "secret", Duration.ofSeconds(2));
    }

    @AfterEach
    void stop() {
        http.stop(0);
    }

    @Test
    void contract() throws Exception {
        Api.Names n = client.names(56);
        assertEquals(57, n.version());
        Api.Name f = n.names().get(0);
        assertTrue(f.active());
        assertFalse(f.premium());
        assertEquals(57, f.version());
        assertEquals("BCrypt-2A", f.librelogin().algo());
        Bcrypt.LibreLoginHash ours = Bcrypt.toLibreLogin(f.password());
        assertEquals(f.librelogin().salt(), ours.salt(), "our split equals the app's");
        assertEquals(f.librelogin().hash(), ours.hash());
        assertTrue(seen.get(0).startsWith("GET /api/plugin/names?after=56"), seen.get(0));
        assertNull(f.bedrock_id());
        assertNull(f.linked());
        Api.Name b = n.names().get(1);
        assertEquals("00000000-0000-0000-0009-01234567890a", b.bedrock_id());
        assertEquals("Friend_1", b.linked().name());
        assertEquals("1b9c0000-0000-3000-8000-000000000000", b.linked().uuid());

        Api.Command c = client.commands().get(0);
        assertEquals(12, c.id());
        assertEquals("lobby", c.kind());
        assertEquals("Friend_1", c.args().get("name").getAsString());
        client.commandResult(12, true, null);
        assertTrue(seen.get(2).startsWith("POST /api/plugin/commands/12 {\"result\":\"done\"}"), seen.get(2));
        client.commandResult(13, false, "x".repeat(600));
        assertTrue(seen.get(3).contains("\"result\":\"failed\",\"message\":\"" + "x".repeat(500) + "\"}"), "500 characters at most");

        client.status(new JsonObject());
        client.refused(new JsonObject());
        assertTrue(seen.get(4).startsWith("POST /api/plugin/status"));
        assertTrue(seen.get(5).startsWith("POST /api/plugin/refused"));
    }

    @Test
    void wrongToken() {
        AccessClient bad = new AccessClient("http://127.0.0.1:" + http.getAddress().getPort(), "other", Duration.ofSeconds(2));
        IOException e = assertThrows(IOException.class, () -> bad.names(0));
        assertEquals("GET /names: HTTP 404", e.getMessage(), "no query strings or data in error messages");
    }

    @Test
    void appDown() {
        AccessClient down = new AccessClient("http://127.0.0.1:1", "secret", Duration.ofMillis(300));
        assertThrows(IOException.class, () -> down.names(0));
    }
}
