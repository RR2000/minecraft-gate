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
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Local copy of the minecraft-access names, saved to a file: when the app is down active players still get in,
 * suspended and reserved names stay out. It keeps name, status, premium, the app version of the name, the version
 * whose password was written to LibreLogin, the operator flag already applied and, for Bedrock names, the Xbox
 * account and the linked Java name: never the hashes.
 */
public final class WhitelistCache {
    /**
     * bedrockId, linkedName, linkedUuid: Bedrock names only (see Api.Name): the Xbox account behind the name and the
     * Java name it plays as.
     */
    public record Entry(String name, String status, boolean premium, long version, long passwordVersion,
                        boolean operator, Boolean operatorApplied, String bedrockId, String linkedName,
                        String linkedUuid) {
        public Entry(String name, String status, boolean premium, long version, long passwordVersion,
                     boolean operator, Boolean operatorApplied) {
            this(name, status, premium, version, passwordVersion, operator, operatorApplied, null, null, null);
        }

        public boolean active() {
            return Api.ACTIVE.equals(status);
        }

        Entry withPasswordVersion(long v) {
            return new Entry(name, status, premium, version, v, operator, operatorApplied, bedrockId, linkedName,
                    linkedUuid);
        }

        Entry withOperatorApplied(Boolean v) {
            return new Entry(name, status, premium, version, passwordVersion, operator, v, bedrockId, linkedName,
                    linkedUuid);
        }

        Entry withStatus(String s) {
            return new Entry(name, s, premium, version, passwordVersion, operator, operatorApplied, bedrockId,
                    linkedName, linkedUuid);
        }
    }

    private record Snapshot(long cursor, List<Entry> names) {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Path file;
    private final Map<String, Entry> names = new HashMap<>();
    private long cursor;
    private boolean dirty;

    public WhitelistCache(Path file) {
        this.file = file;
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    public synchronized Entry get(String name) {
        return names.get(key(name));
    }

    public synchronized boolean active(String name) {
        Entry e = names.get(key(name));
        return e != null && e.active();
    }

    /** Status according to the local copy, null for a name never seen. */
    public synchronized String status(String name) {
        Entry e = names.get(key(name));
        return e == null ? null : e.status();
    }

    /** The last app version seen: the next GET /names asks for what changed after it. */
    public synchronized long cursor() {
        return cursor;
    }

    /** One page of GET /names. Returns the entries before the change (null for new names), in the same order. */
    public synchronized List<Entry> apply(Api.Names page) {
        List<Entry> before = new ArrayList<>();
        for (Api.Name n : page.names()) {
            Entry old = names.get(key(n.name()));
            before.add(old);
            long pw = old != null && old.premium() == n.premium() ? old.passwordVersion() : 0;
            Boolean op = old == null ? null : old.operatorApplied();
            Api.Linked l = n.linked();
            names.put(key(n.name()), new Entry(n.name(), n.status(), n.premium(), n.version(), pw, n.operator(), op,
                    n.bedrock_id(), l == null ? null : l.name(), l == null ? null : l.uuid()));
        }
        cursor = Math.max(cursor, page.version());
        dirty = true;
        return before;
    }

    public synchronized long appliedPasswordVersion(String name) {
        Entry e = names.get(key(name));
        return e == null ? 0 : e.passwordVersion();
    }

    public synchronized void markPasswordApplied(String name, long version) {
        Entry e = names.get(key(name));
        if (e != null && e.passwordVersion() != version) {
            names.put(key(name), e.withPasswordVersion(version));
            dirty = true;
        }
    }

    public synchronized void markOperatorApplied(String name, boolean value) {
        Entry e = names.get(key(name));
        if (e != null && !Boolean.valueOf(value).equals(e.operatorApplied())) {
            names.put(key(name), e.withOperatorApplied(value));
            dirty = true;
        }
    }

    /** Names whose operator flag differs from the one already applied (never applied counts as "not operator"). */
    public synchronized List<Entry> operatorChanges() {
        List<Entry> out = new ArrayList<>();
        for (Entry e : names.values()) {
            boolean want = e.operator() && e.active();
            boolean have = Boolean.TRUE.equals(e.operatorApplied());
            if (want != have) {
                out.add(e);
            }
        }
        return out;
    }

    /** Bans issued from the panel before the app's next answer. */
    public synchronized void suspend(String name) {
        Entry e = names.get(key(name));
        names.put(key(name), e == null ? new Entry(name, Api.SUSPENDED, false, 0, 0, false, null)
                : e.withStatus(Api.SUSPENDED));
        dirty = true;
    }

    public synchronized int size() {
        return names.size();
    }

    public synchronized int activeCount() {
        return (int) names.values().stream().filter(Entry::active).count();
    }

    public synchronized void load() throws IOException {
        if (!Files.exists(file)) {
            return;
        }
        try {
            Snapshot s = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Snapshot.class);
            names.clear();
            if (s != null && s.names() != null) {
                s.names().forEach(e -> names.put(key(e.name()), e));
                cursor = s.cursor();
            }
        } catch (JsonParseException e) {
            throw new IOException("unreadable local copy", e);
        }
        dirty = false;
    }

    /** Writes the file only if something changed (temporary file and rename). */
    public synchronized void saveIfDirty() throws IOException {
        if (!dirty) {
            return;
        }
        Snapshot s = new Snapshot(cursor, new ArrayList<>(names.values()));
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.createDirectories(file.getParent());
        Files.writeString(tmp, GSON.toJson(s), StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        dirty = false;
    }
}
