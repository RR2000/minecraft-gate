package dev.raoulrondinella.minecraftgate;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Copia locale della lista di minecraft-access, salvata in un file: se l'app e' giu' chi e' gia' attivo entra lo
 * stesso, i bannati e i nomi riservati restano fuori. Tiene solo nome, stato, tipo e la versione della password gia'
 * applicata a LibreLogin: mai gli hash.
 */
public final class WhitelistCache {
    public record Entry(String name, String state, String kind, long passwordVersion) {}

    private record Snapshot(String cursor, List<Entry> players, List<String> reserved) {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Path file;
    private final Map<String, Entry> players = new HashMap<>();
    private final Set<String> reserved = new HashSet<>();
    private String cursor;
    private boolean dirty;

    public WhitelistCache(Path file) {
        this.file = file;
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    public synchronized Entry get(String name) {
        return players.get(key(name));
    }

    public synchronized boolean active(String name) {
        Entry e = players.get(key(name));
        return e != null && Api.ACTIVE.equals(e.state());
    }

    public synchronized boolean reserved(String name) {
        return reserved.contains(key(name));
    }

    /** Stato secondo la copia locale: active, banned, reserved o unknown. */
    public synchronized String state(String name) {
        Entry e = players.get(key(name));
        if (e != null) {
            return e.state();
        }
        return reserved.contains(key(name)) ? Api.RESERVED : Api.UNKNOWN;
    }

    public synchronized String cursor() {
        return cursor;
    }

    /** Aggiorna un nome da una risposta dell'app (ingresso o sync). Tiene solo active e banned. */
    public synchronized void put(Api.Player p) {
        String k = key(p.name());
        Entry old = players.get(k);
        if (Api.ACTIVE.equals(p.state()) || Api.BANNED.equals(p.state())) {
            long applied = old != null && p.kind() != null && p.kind().equals(old.kind()) ? old.passwordVersion() : 0;
            Entry e = new Entry(p.name(), p.state(), p.kind(), applied);
            if (!e.equals(old)) {
                players.put(k, e);
                dirty = true;
            }
        } else if (old != null) {
            players.remove(k);
            dirty = true;
        }
        if (Api.RESERVED.equals(p.state())) {
            dirty |= reserved.add(k);
        } else if (Api.ACTIVE.equals(p.state())) {
            dirty |= reserved.remove(k);
        }
    }

    public synchronized void apply(Api.Sync sync) {
        if (sync.full()) {
            Map<String, Entry> before = new HashMap<>(players);
            players.clear();
            for (Api.Player p : nn(sync.players())) {
                Entry old = before.get(key(p.name()));
                if (old != null) {
                    players.put(key(p.name()), old);
                }
                put(p);
            }
        } else {
            nn(sync.players()).forEach(this::put);
        }
        if (sync.reserved() != null) {
            reserved.clear();
            sync.reserved().forEach(n -> reserved.add(key(n)));
        }
        cursor = sync.cursor();
        dirty = true;
    }

    public synchronized long appliedPasswordVersion(String name) {
        Entry e = players.get(key(name));
        return e == null ? 0 : e.passwordVersion();
    }

    public synchronized void markPasswordApplied(String name, long version) {
        Entry e = players.get(key(name));
        if (e != null && e.passwordVersion() != version) {
            players.put(key(name), new Entry(e.name(), e.state(), e.kind(), version));
            dirty = true;
        }
    }

    public synchronized int size() {
        return players.size();
    }

    public synchronized void load() throws IOException {
        if (!Files.exists(file)) {
            return;
        }
        try {
            Snapshot s = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Snapshot.class);
            players.clear();
            reserved.clear();
            if (s != null) {
                nn(s.players()).forEach(e -> players.put(key(e.name()), e));
                nn(s.reserved()).forEach(reserved::add);
                cursor = s.cursor();
            }
        } catch (JsonParseException e) {
            throw new IOException("copia locale illeggibile", e);
        }
        dirty = false;
    }

    /** Scrive il file solo se qualcosa e' cambiato (file temporaneo e rename). */
    public synchronized void saveIfDirty() throws IOException {
        if (!dirty) {
            return;
        }
        Snapshot s = new Snapshot(cursor, new ArrayList<>(players.values()), new ArrayList<>(reserved));
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.createDirectories(file.getParent());
        Files.writeString(tmp, GSON.toJson(s), StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        dirty = false;
    }

    private static <T> List<T> nn(List<T> l) {
        return l == null ? List.of() : l;
    }
}
