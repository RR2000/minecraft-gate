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

/** Il contratto del README contro un server finto. */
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
            if (!"Bearer segreto".equals(auth)) {
                code = 401;
                out = "{}";
            } else if (path.equals("/api/gate/v1/players/Pippo_1")) {
                out = "{\"name\":\"Pippo_1\",\"state\":\"active\",\"kind\":\"offline\",\"password\":{\"hash\":\"h\",\"version\":3}}";
            } else if (path.equals("/api/gate/v1/sync")) {
                out = "{\"cursor\":\"42\",\"full\":false,\"players\":[{\"name\":\"Steve\",\"state\":\"active\",\"kind\":\"premium\"}],"
                        + "\"reserved\":[\"Rugger\"]}";
            } else if (path.equals("/api/gate/v1/commands")) {
                out = "{\"commands\":[{\"id\":\"c1\",\"action\":\"wake\",\"target\":\"sbambapuncs\",\"args\":{}}]}";
            } else {
                out = "";
                code = 204;
            }
            byte[] b = out.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(code, b.length == 0 ? -1 : b.length);
            if (b.length > 0) {
                ex.getResponseBody().write(b);
            }
            ex.close();
        });
        http.start();
        client = new AccessClient("http://127.0.0.1:" + http.getAddress().getPort() + "/", "segreto", Duration.ofSeconds(2));
    }

    @AfterEach
    void stop() {
        http.stop(0);
    }

    @Test
    void contratto() throws Exception {
        Api.Player p = client.player("Pippo_1");
        assertTrue(p.active());
        assertEquals("offline", p.kind());
        assertEquals(3, p.password().version());

        Api.Sync s = client.sync("41");
        assertEquals("42", s.cursor());
        assertEquals("Steve", s.players().get(0).name());
        assertEquals(List.of("Rugger"), s.reserved());
        assertTrue(seen.get(1).startsWith("GET /api/gate/v1/sync?since=41"), seen.get(1));

        Api.Command c = client.commands().get(0);
        assertEquals("wake", c.action());
        client.commandResult("c1", true, "acceso");
        assertTrue(seen.get(3).startsWith("POST /api/gate/v1/commands/c1 {\"ok\":true,\"message\":\"acceso\"}"), seen.get(3));

        JsonObject w = new JsonObject();
        w.addProperty("at", "x");
        client.worlds(w);
        client.events(w);
        assertTrue(seen.get(4).startsWith("POST /api/gate/v1/worlds"));
        assertTrue(seen.get(5).startsWith("POST /api/gate/v1/events"));
    }

    @Test
    void tokenSbagliato() {
        AccessClient bad = new AccessClient("http://127.0.0.1:" + http.getAddress().getPort(), "altro", Duration.ofSeconds(2));
        IOException e = assertThrows(IOException.class, () -> bad.player("Pippo_1"));
        assertFalse(e.getMessage().contains("Pippo_1"), "nessun nome nei messaggi d'errore");
    }

    @Test
    void appGiu() {
        AccessClient down = new AccessClient("http://127.0.0.1:1", "segreto", Duration.ofMillis(300));
        assertThrows(IOException.class, () -> down.sync(null));
    }
}
