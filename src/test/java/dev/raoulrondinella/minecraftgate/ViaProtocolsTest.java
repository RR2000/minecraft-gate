package dev.raoulrondinella.minecraftgate;

import com.velocitypowered.api.proxy.server.ServerPing;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;
import org.slf4j.helpers.NOPLogger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ViaProtocolsTest {

    /** ViaVersion's list as the gate sees it: current protocol per server, the protocols it knows, the calls. */
    static final class FakeVia implements ViaProtocols.Api {
        final Map<String, Integer> current = new HashMap<>();
        final Set<Integer> known = Set.of(775, 776, 777, 778);
        final List<String> sets = new ArrayList<>();
        boolean ready = true;
        boolean broken;

        @Override
        public Integer current(String server) {
            if (broken) {
                throw new IllegalStateException("API changed");
            }
            return ready ? current.getOrDefault(server, 777) : null;
        }

        @Override
        public boolean registered(int protocol) {
            return known.contains(protocol);
        }

        @Override
        public void set(String server, int protocol) {
            sets.add(server + "=" + protocol);
            current.put(server, protocol);
        }
    }

    private static ServerPing ping(int protocol, String name) {
        return new ServerPing(new ServerPing.Version(protocol, name), null, Component.empty(), null);
    }

    @Test
    void aWorldThatAnswersWritesItsProtocolOnlyWhenItChanges() {
        FakeVia api = new FakeVia();
        ViaProtocols via = new ViaProtocols(NOPLogger.NOP_LOGGER, api, List.of("skyblock", "sbambapuncs"));
        via.seen("skyblock", ping(777, "Paper 26.3"));        // same as the fixed list: nothing to do
        assertEquals(List.of(), api.sets);
        via.seen("sbambapuncs", ping(778, "Paper 26.4"));     // LATEST moved on: the real one goes in
        via.seen("sbambapuncs", ping(778, "Paper 26.4"));     // the next ping: already there
        assertEquals(List.of("sbambapuncs=778"), api.sets);
        assertTrue(via.on());
    }

    @Test
    void notAWorldNotTheProxyNotUnknown() {
        FakeVia api = new FakeVia();
        ViaProtocols via = new ViaProtocols(NOPLogger.NOP_LOGGER, api, List.of("skyblock"));
        via.seen("lobby", ping(776, "PicoLimbo"));            // limbos follow "default" of the config
        via.seen("skyblock", ping(776, "Velocity 4.3.1"));     // the proxy answering for a missing world
        via.seen("skyblock", ping(999, "Paper 99"));           // unknown to ViaVersion: never set
        via.seen("skyblock", ping(-1, "Paper"));
        via.seen("skyblock", null);
        assertEquals(List.of(), api.sets);
        assertTrue(via.on());
    }

    @Test
    void viaNotReadyYetIsSkippedNotTurnedOff() {
        FakeVia api = new FakeVia();
        api.ready = false;
        ViaProtocols via = new ViaProtocols(NOPLogger.NOP_LOGGER, api, List.of("skyblock"));
        via.seen("skyblock", ping(778, "Paper 26.4"));
        assertEquals(List.of(), api.sets);
        assertTrue(via.on());
        api.ready = true;
        via.seen("skyblock", ping(778, "Paper 26.4"));
        assertEquals(List.of("skyblock=778"), api.sets);
    }

    @Test
    void aBrokenApiTurnsItselfOff() {
        FakeVia api = new FakeVia();
        api.broken = true;
        ViaProtocols via = new ViaProtocols(NOPLogger.NOP_LOGGER, api, List.of("skyblock"));
        via.seen("skyblock", ping(778, "Paper 26.4"));
        assertFalse(via.on());
        api.broken = false;
        via.seen("skyblock", ping(778, "Paper 26.4"));        // off for good: ViaVersion keeps its config
        assertEquals(List.of(), api.sets);
    }

    @Test
    void withoutViaVersionNothingHappens() {
        assertFalse(ViaProtocols.OFF.on());
        ViaProtocols.OFF.seen("skyblock", ping(778, "Paper 26.4"));
    }
}
