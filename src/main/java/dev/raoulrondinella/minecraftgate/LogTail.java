package dev.raoulrondinella.minecraftgate;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import dev.raoulrondinella.minecraftgate.runtime.DockerHttp;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the logs of the proxy and of the worlds for the console of the panel: GET
 * /containers/minecraft-.../logs?timestamps=1&since=...&tail=500 through the socket-proxy (read only; no attach, no
 * exec), every few seconds. Each container keeps a cursor (the time of its last line, in logs-cursor.json) so a
 * restart of the proxy goes on from where it was. Lines go to {@link ConsoleFeed}; the app masks the addresses.
 */
final class LogTail {
    private static final Gson GSON = new Gson();
    private static final int TAIL = 500;

    /** One line of a container log: Docker's timestamp and the text. */
    record Line(Instant at, String text) {}

    private final DockerHttp docker;
    private final Logger log;
    private final ConsoleFeed feed;
    private final Path cursorFile;
    /** source in the console ("proxy" or the world) -> container name */
    private final Map<String, String> containers = new LinkedHashMap<>();
    private final Map<String, Instant> cursors = new LinkedHashMap<>();
    private final Map<String, Instant> backoff = new LinkedHashMap<>();
    private boolean dirty;
    private Instant lastSave = Instant.EPOCH;
    private volatile boolean warnedForbidden;

    LogTail(DockerHttp docker, Logger log, ConsoleFeed feed, GateConfig cfg, Path dataDir, Instant proxyStart) {
        this.docker = docker;
        this.log = log;
        this.feed = feed;
        this.cursorFile = dataDir.resolve("logs-cursor.json");
        containers.put("proxy", cfg.proxyContainer());
        for (String w : cfg.worlds()) {
            containers.put(w, cfg.containerPrefix() + w);
        }
        load();
        // first start: the proxy from its own start (the boot lines), the worlds from now on
        cursors.putIfAbsent("proxy", proxyStart.minusSeconds(5));
        Instant now = Instant.now();
        containers.keySet().forEach(k -> cursors.putIfAbsent(k, now));
    }

    /** One round over the containers; called by the scheduler, never on an event thread. */
    synchronized void pollOnce() {
        Instant now = Instant.now();
        for (Map.Entry<String, String> c : containers.entrySet()) {
            String source = c.getKey();
            Instant wait = backoff.get(source);
            if (wait != null && now.isBefore(wait)) {
                continue;
            }
            try {
                Instant since = cursors.get(source);
                byte[] body = docker.getBytes("/containers/" + docker.name(c.getValue()) + "/logs?stdout=1&stderr=1"
                        + "&timestamps=1&tail=" + TAIL + "&since=" + since(since), Duration.ofSeconds(5));
                Instant last = since;
                for (Line l : parse(body)) {
                    if (!l.at().isAfter(since)) {
                        continue;           // "since" is inclusive: the last line of the previous round
                    }
                    feed.log(source, l.at(), l.text());
                    if (l.at().isAfter(last)) {
                        last = l.at();
                    }
                }
                if (!last.equals(since)) {
                    cursors.put(source, last);
                    dirty = true;
                }
                backoff.remove(source);
            } catch (DockerHttp.StatusException e) {
                if (e.status() == 403 && !warnedForbidden) {
                    warnedForbidden = true;
                    log.warn("console: the socket-proxy does not allow reading container logs (GET .../logs): "
                            + "the console gets only chat, joins and leaves");
                }
                // a container that does not exist (404) or is not allowed (403): ask again in 5 minutes
                backoff.put(source, now.plus(Duration.ofMinutes(5)));
            } catch (IOException | RuntimeException e) {
                backoff.put(source, now.plusSeconds(30));
            }
        }
        if (dirty && lastSave.isBefore(now.minusSeconds(30))) {
            save();
        }
    }

    /** Docker's "since": unix seconds with nanoseconds. */
    static String since(Instant t) {
        return t.getEpochSecond() + "." + String.format("%09d", t.getNano());
    }

    /**
     * The body of GET .../logs: without a TTY a sequence of frames (1 byte stream, 3 zero bytes, 4 bytes length
     * big-endian, the payload); with a TTY the raw text. Each line starts with an RFC 3339 timestamp.
     */
    static List<Line> parse(byte[] body) {
        StringBuilder text = new StringBuilder();
        boolean framed = body.length >= 8 && body[0] <= 2 && body[0] >= 0 && body[1] == 0 && body[2] == 0 && body[3] == 0;
        if (framed) {
            int i = 0;
            while (i + 8 <= body.length) {
                int size = ((body[i + 4] & 0xff) << 24) | ((body[i + 5] & 0xff) << 16) | ((body[i + 6] & 0xff) << 8)
                        | (body[i + 7] & 0xff);
                int end = Math.min(body.length, i + 8 + Math.max(size, 0));
                text.append(new String(body, i + 8, end - i - 8, StandardCharsets.UTF_8));
                i = end;
            }
        } else {
            text.append(new String(body, StandardCharsets.UTF_8));
        }
        List<Line> out = new ArrayList<>();
        for (String raw : text.toString().split("\n")) {
            String l = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            int sp = l.indexOf(' ');
            if (sp < 20) {
                continue;
            }
            try {
                out.add(new Line(Instant.parse(l.substring(0, sp)), l.substring(sp + 1)));
            } catch (DateTimeParseException e) {
                // not a line of ours
            }
        }
        return out;
    }

    private void load() {
        try {
            if (Files.exists(cursorFile)) {
                Map<String, String> m = GSON.fromJson(Files.readString(cursorFile, StandardCharsets.UTF_8),
                        new TypeToken<Map<String, String>>() { }.getType());
                if (m != null) {
                    m.forEach((k, v) -> {
                        if (containers.containsKey(k)) {
                            try {
                                cursors.put(k, Instant.parse(v));
                            } catch (DateTimeParseException e) {
                                // ignored: starts from now
                            }
                        }
                    });
                }
            }
        } catch (IOException | RuntimeException e) {
            log.warn("console: unreadable log cursors, starting from now");
        }
    }

    synchronized void save() {
        Map<String, String> m = new LinkedHashMap<>();
        cursors.forEach((k, v) -> m.put(k, v.toString()));
        try {
            Files.writeString(cursorFile, GSON.toJson(m), StandardCharsets.UTF_8);
            dirty = false;
            lastSave = Instant.now();
        } catch (IOException e) {
            log.warn("console: log cursors not saved: {}", e.getMessage());
        }
    }
}
