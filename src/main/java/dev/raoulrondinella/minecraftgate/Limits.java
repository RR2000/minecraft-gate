package dev.raoulrondinella.minecraftgate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * Limiti per indirizzo (chiave da {@link Net#limitKey}), solo in memoria:
 * giocatori in attesa contemporanei (per indirizzo e in totale), link all'ora, raffiche di tentativi d'ingresso.
 */
public final class Limits {
    public enum Burst { NONE, STARTED, BLOCKED }

    public record Settings(int pendingPerIp, int pendingTotal, int linksPerIpHour,
                           int burstAttempts, Duration burstWindow, Duration burstBlock) {}

    private final Settings s;
    private final Clock clock;
    private final Map<String, Integer> pending = new HashMap<>();
    private int pendingTotal;
    private final Map<String, Deque<Instant>> links = new HashMap<>();
    private final Map<String, Deque<Instant>> attempts = new HashMap<>();
    private final Map<String, Instant> blockedUntil = new HashMap<>();

    public Limits(Settings settings, Clock clock) {
        this.s = settings;
        this.clock = clock;
    }

    /** Un posto nel limbo d'attesa: false se l'indirizzo o il totale sono al massimo. */
    public synchronized boolean enterPending(String ip) {
        int n = pending.getOrDefault(ip, 0);
        if (n >= s.pendingPerIp() || pendingTotal >= s.pendingTotal()) {
            return false;
        }
        pending.put(ip, n + 1);
        pendingTotal++;
        return true;
    }

    public synchronized void leavePending(String ip) {
        Integer n = pending.get(ip);
        if (n == null) {
            return;
        }
        if (n <= 1) {
            pending.remove(ip);
        } else {
            pending.put(ip, n - 1);
        }
        pendingTotal = Math.max(0, pendingTotal - 1);
    }

    public synchronized int pendingTotal() {
        return pendingTotal;
    }

    /** Un link in piu' per l'indirizzo nell'ultima ora: false (e non conta) se e' al massimo. */
    public synchronized boolean issueLink(String ip) {
        Instant now = clock.instant();
        Deque<Instant> q = links.computeIfAbsent(ip, k -> new ArrayDeque<>());
        trim(q, now.minus(Duration.ofHours(1)));
        if (q.size() >= s.linksPerIpHour()) {
            return false;
        }
        q.addLast(now);
        return true;
    }

    /**
     * Un tentativo d'ingresso. STARTED la prima volta che l'indirizzo supera la soglia (da riportare all'app),
     * BLOCKED finche' dura il blocco, NONE altrimenti.
     */
    public synchronized Burst attempt(String ip) {
        Instant now = clock.instant();
        Instant until = blockedUntil.get(ip);
        if (until != null) {
            if (now.isBefore(until)) {
                return Burst.BLOCKED;
            }
            blockedUntil.remove(ip);
        }
        Deque<Instant> q = attempts.computeIfAbsent(ip, k -> new ArrayDeque<>());
        trim(q, now.minus(s.burstWindow()));
        q.addLast(now);
        if (q.size() > s.burstAttempts()) {
            q.clear();
            blockedUntil.put(ip, now.plus(s.burstBlock()));
            return Burst.STARTED;
        }
        return Burst.NONE;
    }

    /** Pulizia periodica delle code vuote o scadute. */
    public synchronized void sweep() {
        Instant now = clock.instant();
        links.values().forEach(q -> trim(q, now.minus(Duration.ofHours(1))));
        links.values().removeIf(Deque::isEmpty);
        attempts.values().forEach(q -> trim(q, now.minus(s.burstWindow())));
        attempts.values().removeIf(Deque::isEmpty);
        blockedUntil.values().removeIf(now::isAfter);
    }

    private static void trim(Deque<Instant> q, Instant oldest) {
        while (!q.isEmpty() && q.peekFirst().isBefore(oldest)) {
            q.removeFirst();
        }
    }
}
