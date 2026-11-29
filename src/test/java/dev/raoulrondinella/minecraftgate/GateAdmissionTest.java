package dev.raoulrondinella.minecraftgate;

import org.junit.jupiter.api.Test;

import static dev.raoulrondinella.minecraftgate.Gate.Admission.*;
import static org.junit.jupiter.api.Assertions.*;

class GateAdmissionTest {
    private static WhitelistCache.Entry entry(String name, String status, boolean premium) {
        return new WhitelistCache.Entry(name, status, premium, 1, 0, false, null);
    }

    @Test
    void reservedNameWaitsWithTheLinkToClaimIt() {
        // the old crew's name joins like a new one: waiting room and link (a claim), never a world
        assertEquals(WAIT, Gate.admission(entry("Old_Friend", Api.RESERVED, false), "Old_Friend", false));
        assertEquals(WAIT, Gate.admission(entry("Old_Friend", Api.RESERVED, false), "Old_Friend", true));
        // claimed from the link: still waiting until an approver says yes
        assertEquals(WAIT, Gate.admission(entry("Old_Friend", Api.REQUESTED, false), "Old_Friend", false));
        // approved: plays (the offline UUID of the same spelling, so the same inventory)
        assertEquals(PLAY, Gate.admission(entry("Old_Friend", Api.ACTIVE, false), "Old_Friend", false));
    }

    @Test
    void reservedNameOnlyWithTheExactSpelling() {
        assertEquals(WRONG_CASE, Gate.admission(entry("Old_Friend", Api.RESERVED, false), "old_friend", false));
        // other statuses do not care about the case (LibreLogin checks it for accounts it knows)
        assertEquals(WAIT, Gate.admission(entry("Old_Friend", Api.REJECTED, false), "old_friend", false));
    }

    @Test
    void theOtherStatuses() {
        assertEquals(WAIT, Gate.admission(null, "Stranger", false));
        assertEquals(WAIT, Gate.admission(entry("Pippo", Api.REJECTED, false), "Pippo", false));
        assertEquals(SUSPENDED, Gate.admission(entry("Pippo", Api.SUSPENDED, false), "Pippo", false));
        assertEquals(WRONG_TYPE, Gate.admission(entry("Steve", Api.ACTIVE, true), "Steve", false));
        assertEquals(WRONG_TYPE, Gate.admission(entry("Pippo", Api.ACTIVE, false), "Pippo", true));
        assertEquals(PLAY, Gate.admission(entry("Steve", Api.ACTIVE, true), "Steve", true));
    }

    @Test
    void offlineNamesOfTheAppKeepAnOfflineLibreLoginRow() {
        // reserved as offline, claimed or requested offline, active offline: the row is made before LibreLogin asks
        // Mojang, and kept when a waiting player leaves
        assertTrue(Gate.keepsOfflineRow(entry("Old_Friend", Api.RESERVED, false)));
        assertTrue(Gate.keepsOfflineRow(entry("Old_Friend", Api.REQUESTED, false)));
        assertTrue(Gate.keepsOfflineRow(entry("Old_Friend", Api.ACTIVE, false)));
        // premium names: LibreLogin and Mojang decide; rejected, suspended and unknown names: nothing kept
        assertFalse(Gate.keepsOfflineRow(entry("Steve", Api.RESERVED, true)));
        assertFalse(Gate.keepsOfflineRow(entry("Steve", Api.ACTIVE, true)));
        assertFalse(Gate.keepsOfflineRow(entry("Pippo", Api.REJECTED, false)));
        assertFalse(Gate.keepsOfflineRow(entry("Pippo", Api.SUSPENDED, false)));
        assertFalse(Gate.keepsOfflineRow(null));
    }
}
