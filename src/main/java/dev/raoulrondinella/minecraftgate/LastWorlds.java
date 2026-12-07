package dev.raoulrondinella.minecraftgate;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The last world of every player, by the name the gate sees (a linked Bedrock player: the Java name), saved to a file
 * in the plugin's folder. Only names of worlds; written when a player reaches a world.
 */
final class LastWorlds {
    private static final Gson GSON = new Gson();
    private final Path file;
    private final Map<String, String> worlds = new HashMap<>();

    LastWorlds(Path file) {
        this.file = file;
    }

    synchronized void load() throws IOException {
        worlds.clear();
        if (!Files.exists(file)) {
            return;
        }
        try {
            Map<String, String> m = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8),
                    new TypeToken<Map<String, String>>() {}.getType());
            if (m != null) {
                m.forEach((k, v) -> {
                    if (k != null && v != null) {
                        worlds.put(key(k), v);
                    }
                });
            }
        } catch (JsonParseException e) {
            throw new IOException("bad file " + file.getFileName(), e);
        }
    }

    synchronized String get(String name) {
        return name == null ? null : worlds.get(key(name));
    }

    /** @return true when it changed (and was saved) */
    synchronized boolean put(String name, String world) throws IOException {
        if (world.equals(worlds.put(key(name), world))) {
            return false;
        }
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, GSON.toJson(worlds), StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return true;
    }

    /** The worlds of the menu: the player's last world first (if it is still one of them), then the others in order. */
    static List<String> order(List<String> worlds, String last) {
        List<String> out = new ArrayList<>(worlds.size());
        if (last != null && worlds.contains(last)) {
            out.add(last);
        }
        for (String w : worlds) {
            if (!w.equals(last)) {
                out.add(w);
            }
        }
        return out;
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
