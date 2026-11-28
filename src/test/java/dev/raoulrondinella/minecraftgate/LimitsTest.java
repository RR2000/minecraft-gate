package dev.raoulrondinella.minecraftgate;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class LimitsTest {
    final MutableClock clock = new MutableClock(Instant.parse("2026-11-28T18:00:00Z"));
    final Limits limits = new Limits(new Limits.Settings(2, 3, 5, 20, Duration.ofSeconds(60), Duration.ofMinutes(10)), clock);

    @Test
    void attesaPerIndirizzoEInTotale() {
        assertTrue(limits.enterPending("1.1.1.1"));
        assertTrue(limits.enterPending("1.1.1.1"));
        assertFalse(limits.enterPending("1.1.1.1"), "massimo 2 per indirizzo");
        assertTrue(limits.enterPending("2.2.2.2"));
        assertFalse(limits.enterPending("3.3.3.3"), "massimo 3 in totale");
        limits.leavePending("1.1.1.1");
        assertTrue(limits.enterPending("3.3.3.3"));
        assertEquals(3, limits.pendingTotal());
        limits.leavePending("9.9.9.9"); // mai entrato: niente
        assertEquals(3, limits.pendingTotal());
    }

    @Test
    void linkAllOraConFinestraScorrevole() {
        for (int i = 0; i < 5; i++) {
            assertTrue(limits.issueLink("1.1.1.1"));
            clock.advance(Duration.ofMinutes(10));
        }
        assertFalse(limits.issueLink("1.1.1.1"), "sesto link nella stessa ora");
        assertTrue(limits.issueLink("2.2.2.2"), "altro indirizzo");
        clock.advance(Duration.ofMinutes(11)); // il primo esce dalla finestra
        assertTrue(limits.issueLink("1.1.1.1"));
        assertFalse(limits.issueLink("1.1.1.1"));
    }

    @Test
    void raffica() {
        for (int i = 0; i < 20; i++) {
            assertEquals(Limits.Burst.NONE, limits.attempt("1.1.1.1"));
        }
        assertEquals(Limits.Burst.STARTED, limits.attempt("1.1.1.1"), "il 21esimo in un minuto");
        assertEquals(Limits.Burst.BLOCKED, limits.attempt("1.1.1.1"));
        assertEquals(Limits.Burst.NONE, limits.attempt("2.2.2.2"));
        clock.advance(Duration.ofMinutes(10));
        assertEquals(Limits.Burst.NONE, limits.attempt("1.1.1.1"), "blocco finito");
    }

    @Test
    void tentativiLentiNonSonoRaffica() {
        for (int i = 0; i < 100; i++) {
            assertEquals(Limits.Burst.NONE, limits.attempt("1.1.1.1"));
            clock.advance(Duration.ofSeconds(4));
        }
        limits.sweep();
    }
}
