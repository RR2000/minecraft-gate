package dev.raoulrondinella.minecraftgate;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static dev.raoulrondinella.minecraftgate.BedrockLinks.Admission.*;
import static org.junit.jupiter.api.Assertions.*;

class BedrockLinksTest {
    static final UUID XBOX = new UUID(0, 0x901234567890aL);
    static final UUID OTHER_XBOX = new UUID(0, 0x9999999999999L);

    static WhitelistCache.Entry bedrock(String status, UUID xbox, String linked) {
        return new WhitelistCache.Entry(".Pippo_Phone", status, true, 1, 0, false, null,
                xbox == null ? null : xbox.toString(), linked,
                linked == null ? null : LinkTokens.crackedUuid(linked).toString());
    }

    static WhitelistCache.Entry java(String name, String status, boolean premium) {
        return new WhitelistCache.Entry(name, status, premium, 1, 0, false, null);
    }

    @Test
    void aLinkedNamePlaysAsTheJavaNameWithItsCrackedUuid() {
        // offline and premium names alike: the worlds use the CRACKED UUID for both
        for (String name : new String[] {"Pippo", "PippoPro"}) {
            BedrockLinks.Link l = BedrockLinks.forJoin(bedrock(Api.ACTIVE, XBOX, name), XBOX);
            assertNotNull(l);
            assertEquals(name, l.javaName());
            assertEquals(UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes()), l.javaUuid());
            assertEquals(XBOX, l.bedrockId());
        }
    }

    @Test
    void anythingElsePlaysAsItself() {
        assertNull(BedrockLinks.forJoin(null, XBOX), "unknown name");
        assertNull(BedrockLinks.forJoin(bedrock(Api.ACTIVE, XBOX, null), XBOX), "not linked");
        assertNull(BedrockLinks.forJoin(bedrock(Api.ACTIVE, XBOX, "Pippo"), OTHER_XBOX),
                "the gamertag now belongs to another Xbox account");
        assertNull(BedrockLinks.forJoin(bedrock(Api.ACTIVE, null, "Pippo"), XBOX), "Xbox account never seen");
        assertNull(BedrockLinks.forJoin(bedrock(Api.SUSPENDED, XBOX, "Pippo"), XBOX), "suspended Bedrock name");
        assertNull(BedrockLinks.forJoin(bedrock(Api.REQUESTED, XBOX, "Pippo"), XBOX), "not active");
        assertNull(BedrockLinks.forJoin(bedrock(Api.ACTIVE, XBOX, "Pippo"), null));
        // a link whose UUID is not the CRACKED one of the name (a bad app answer): never someone else's UUID
        WhitelistCache.Entry odd = new WhitelistCache.Entry(".Pippo_Phone", Api.ACTIVE, true, 1, 0, false, null,
                XBOX.toString(), "Pippo", LinkTokens.crackedUuid("Steve").toString());
        assertNull(BedrockLinks.forJoin(odd, XBOX));
        WhitelistCache.Entry garbage = new WhitelistCache.Entry(".Pippo_Phone", Api.ACTIVE, true, 1, 0, false, null,
                "not-a-uuid", "Pippo", "also-not");
        assertNull(BedrockLinks.forJoin(garbage, XBOX));
    }

    @Test
    void atLoginTheLinkMustStillHold() {
        UUID pippo = LinkTokens.crackedUuid("Pippo");
        WhitelistCache.Entry b = bedrock(Api.ACTIVE, XBOX, "Pippo");
        assertEquals(PLAY, BedrockLinks.admission(b, java("Pippo", Api.ACTIVE, false), XBOX, "Pippo", pippo));
        assertEquals(PLAY, BedrockLinks.admission(b, java("Pippo", Api.ACTIVE, true), XBOX, "Pippo", pippo));
        assertEquals(SUSPENDED, BedrockLinks.admission(b, java("Pippo", Api.SUSPENDED, false), XBOX, "Pippo", pippo));
        assertEquals(NOT_ACTIVE, BedrockLinks.admission(b, java("Pippo", Api.REJECTED, false), XBOX, "Pippo", pippo));
        assertEquals(NOT_ACTIVE, BedrockLinks.admission(b, null, XBOX, "Pippo", pippo));
        // separated or moved to another name since the handshake
        assertEquals(NO_LINK, BedrockLinks.admission(bedrock(Api.ACTIVE, XBOX, null),
                java("Pippo", Api.ACTIVE, false), XBOX, "Pippo", pippo));
        assertEquals(NO_LINK, BedrockLinks.admission(bedrock(Api.ACTIVE, XBOX, "Steve"),
                java("Pippo", Api.ACTIVE, false), XBOX, "Pippo", pippo));
        // Floodgate does not know the join (no LinkedJoin) or the profile is not the linked one
        assertEquals(NO_LINK, BedrockLinks.admission(null, java("Pippo", Api.ACTIVE, false), null, "Pippo", pippo));
        assertEquals(NO_LINK, BedrockLinks.admission(b, java("Pippo", Api.ACTIVE, false), XBOX, "pippo", pippo));
        assertEquals(NO_LINK, BedrockLinks.admission(b, java("Pippo", Api.ACTIVE, false), XBOX, "Pippo",
                LinkTokens.crackedUuid("Steve")));
        assertEquals(NO_LINK, BedrockLinks.admission(b, java("Pippo", Api.ACTIVE, false), OTHER_XBOX, "Pippo", pippo));
        // never a Bedrock name as the target
        assertEquals(NOT_ACTIVE, BedrockLinks.admission(b, java(".Pippo", Api.ACTIVE, true), XBOX, "Pippo", pippo));
    }

    @Test
    void aGamertagTakenByAnotherXboxAccount() {
        assertTrue(BedrockLinks.otherXbox(bedrock(Api.ACTIVE, XBOX, null), OTHER_XBOX));
        assertFalse(BedrockLinks.otherXbox(bedrock(Api.ACTIVE, XBOX, null), XBOX));
        assertFalse(BedrockLinks.otherXbox(bedrock(Api.ACTIVE, null, null), OTHER_XBOX), "never seen: first one wins");
        assertFalse(BedrockLinks.otherXbox(null, OTHER_XBOX));
    }
}
