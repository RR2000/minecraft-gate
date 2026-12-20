package dev.raoulrondinella.minecraftgate;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * All configuration comes from environment variables of the proxy container (README, "Configuration").
 * Secrets: NAME or NAME_FILE (path of a file, for Docker secrets). Never logged.
 */
public record GateConfig(
        String appUrl, Duration appTimeout, Duration syncEvery, Duration commandsEvery, Duration worldsEvery,
        String siteUrl, String linkBase, Duration linkTtl,
        String waitServer, String lobbyServer, Duration waitTime,
        Limits.Settings limits,
        List<String> worlds,
        String dockerEndpoint, String containerPrefix, String backupContainer, Duration backupTimeout,
        int rconPort,
        Duration logsEvery, String proxyContainer, String loginServer, String versionsFile,
        String pluginToken, String linkKey, String rconPassword) {

    /** Variables and defaults, in order: the same table as the README. */
    public static final Map<String, String> DEFAULTS = new LinkedHashMap<>();

    static {
        DEFAULTS.put("MC_ACCESS_URL", "http://minecraft_web:8081");
        DEFAULTS.put("MC_GATE_APP_TIMEOUT_MS", "2000");
        DEFAULTS.put("MC_GATE_SYNC_SECONDS", "10");
        DEFAULTS.put("MC_GATE_COMMANDS_SECONDS", "3");
        DEFAULTS.put("MC_GATE_WORLDS_SECONDS", "30");
        DEFAULTS.put("MC_GATE_SITE_URL", "https://minecraft.raoulrondinella.dev");
        DEFAULTS.put("MC_GATE_LINK_BASE", "");
        DEFAULTS.put("MC_GATE_LINK_MINUTES", "15");
        DEFAULTS.put("MC_GATE_WAIT_SERVER", "waiting");
        DEFAULTS.put("MC_GATE_LOBBY_SERVER", "lobby");
        DEFAULTS.put("MC_GATE_WAIT_MINUTES", "5");
        DEFAULTS.put("MC_GATE_WAIT_PER_IP", "2");
        DEFAULTS.put("MC_GATE_WAIT_TOTAL", "10");
        DEFAULTS.put("MC_GATE_LINKS_PER_IP_HOUR", "5");
        DEFAULTS.put("MC_GATE_BURST_ATTEMPTS", "10");
        DEFAULTS.put("MC_GATE_BURST_WINDOW_SECONDS", "60");
        DEFAULTS.put("MC_GATE_BURST_BLOCK_MINUTES", "10");
        DEFAULTS.put("MC_GATE_WORLDS", "sbambapuncs,val-di-susa,beirut,vecchia-lobby,raoul-server,small-pps");
        DEFAULTS.put("MC_GATE_DOCKER_ENDPOINT", "tcp://minecraft-docker:2375");
        DEFAULTS.put("MC_GATE_CONTAINER_PREFIX", "minecraft-");
        DEFAULTS.put("MC_GATE_BACKUP_CONTAINER", "minecraft-backup");
        DEFAULTS.put("MC_GATE_BACKUP_TIMEOUT_MINUTES", "60");
        DEFAULTS.put("MC_GATE_RCON_PORT", "25575");
        DEFAULTS.put("MC_GATE_LOGS_SECONDS", "2");
        DEFAULTS.put("MC_GATE_PROXY_CONTAINER", "minecraft-proxy");
        DEFAULTS.put("MC_GATE_LOGIN_SERVER", "login");
        DEFAULTS.put("MC_GATE_VERSIONS_FILE", "/versions/versions.json");
    }

    public static GateConfig from(Function<String, String> env) throws IOException {
        Function<String, String> get = k -> {
            String v = env.apply(k);
            return v != null ? v.trim() : DEFAULTS.get(k);
        };
        Function<String, Long> num = k -> {
            try {
                return Long.parseLong(get.apply(k));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(k + " is not a number");
            }
        };
        String siteUrl = siteUrl(get.apply("MC_GATE_SITE_URL"));
        String linkBase = get.apply("MC_GATE_LINK_BASE");
        return new GateConfig(
                get.apply("MC_ACCESS_URL"),
                Duration.ofMillis(num.apply("MC_GATE_APP_TIMEOUT_MS")),
                Duration.ofSeconds(num.apply("MC_GATE_SYNC_SECONDS")),
                Duration.ofSeconds(num.apply("MC_GATE_COMMANDS_SECONDS")),
                Duration.ofSeconds(num.apply("MC_GATE_WORLDS_SECONDS")),
                siteUrl,
                linkBase.isEmpty() ? siteUrl + "/c/" : linkBase,
                Duration.ofMinutes(num.apply("MC_GATE_LINK_MINUTES")),
                get.apply("MC_GATE_WAIT_SERVER"),
                get.apply("MC_GATE_LOBBY_SERVER"),
                Duration.ofMinutes(num.apply("MC_GATE_WAIT_MINUTES")),
                new Limits.Settings(
                        num.apply("MC_GATE_WAIT_PER_IP").intValue(),
                        num.apply("MC_GATE_WAIT_TOTAL").intValue(),
                        num.apply("MC_GATE_LINKS_PER_IP_HOUR").intValue(),
                        num.apply("MC_GATE_BURST_ATTEMPTS").intValue(),
                        Duration.ofSeconds(num.apply("MC_GATE_BURST_WINDOW_SECONDS")),
                        Duration.ofMinutes(num.apply("MC_GATE_BURST_BLOCK_MINUTES"))),
                Arrays.stream(get.apply("MC_GATE_WORLDS").split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList(),
                get.apply("MC_GATE_DOCKER_ENDPOINT"),
                get.apply("MC_GATE_CONTAINER_PREFIX"),
                get.apply("MC_GATE_BACKUP_CONTAINER"),
                Duration.ofMinutes(num.apply("MC_GATE_BACKUP_TIMEOUT_MINUTES")),
                num.apply("MC_GATE_RCON_PORT").intValue(),
                Duration.ofSeconds(num.apply("MC_GATE_LOGS_SECONDS")),
                get.apply("MC_GATE_PROXY_CONTAINER"),
                get.apply("MC_GATE_LOGIN_SERVER"),
                get.apply("MC_GATE_VERSIONS_FILE"),
                secret(env, "MC_PLUGIN_TOKEN"),
                secret(env, "MC_LINK_KEY"),
                secret(env, "MC_RCON_PASSWORD"));
    }

    /** The site URL without the trailing slash; only http(s) with a host. */
    static String siteUrl(String v) {
        String u = v.endsWith("/") ? v.substring(0, v.length() - 1) : v;
        URI uri;
        try {
            uri = new URI(u);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("MC_GATE_SITE_URL is not a URL");
        }
        if (!("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) || uri.getHost() == null) {
            throw new IllegalArgumentException("MC_GATE_SITE_URL must be http(s)://<host>");
        }
        return u;
    }

    /** The site as players read it in the texts: the host name (minecraft.raoulrondinella.dev). */
    public String site() {
        return URI.create(siteUrl).getHost();
    }

    static String secret(Function<String, String> env, String name) throws IOException {
        String v = env.apply(name);
        if (v != null && !v.isBlank()) {
            return v.trim();
        }
        String f = env.apply(name + "_FILE");
        if (f != null && !f.isBlank()) {
            return Files.readString(Path.of(f), StandardCharsets.UTF_8).trim();
        }
        return null;
    }

    /** What is missing to start (empty = all good). Without token or key joining stays closed. */
    public List<String> missing() {
        List<String> m = new java.util.ArrayList<>();
        if (pluginToken == null) {
            m.add("MC_PLUGIN_TOKEN");
        }
        if (linkKey == null || linkKey.length() < 32) {
            m.add("MC_LINK_KEY (at least 32 characters)");
        }
        return m;
    }

    @Override
    public String toString() {
        return "GateConfig[app=" + appUrl + ", site=" + siteUrl + ", worlds=" + worlds + ", docker=" + dockerEndpoint + "]";
    }
}
