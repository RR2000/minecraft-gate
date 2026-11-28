package dev.raoulrondinella.minecraftgate;

import com.velocitypowered.api.scheduler.ScheduledTask;

import java.time.Instant;
import java.util.UUID;

/** Un giocatore connesso al proxy. pending = nel limbo d'attesa, nessun mondo. */
final class Session {
    final UUID uuid;
    final String name;
    final String ipKey;
    final String net;
    final boolean premium;
    /** quando LibreLogin ha visto il nome (PreLogin): le righe che crea da li' in poi sono di questa connessione */
    final Instant seenAt;
    final Instant joinedAt;
    volatile boolean pending;
    volatile String link;
    volatile ScheduledTask kick;
    volatile ScheduledTask reminder;

    Session(UUID uuid, String name, String ipKey, String net, boolean premium, Instant seenAt, boolean pending) {
        this.uuid = uuid;
        this.name = name;
        this.ipKey = ipKey;
        this.net = net;
        this.premium = premium;
        this.seenAt = seenAt;
        this.joinedAt = Instant.now();
        this.pending = pending;
    }

    void cancelTasks() {
        ScheduledTask k = kick;
        ScheduledTask r = reminder;
        if (k != null) {
            k.cancel();
        }
        if (r != null) {
            r.cancel();
        }
    }
}
