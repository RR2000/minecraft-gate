package dev.raoulrondinella.minecraftgate;

import java.util.UUID;

/**
 * Bedrock and Java as one player. The owner of a Bedrock name (".Gamertag") and of a Java name links them on the
 * minecraft-access site; GET /names then gives the Bedrock name its Xbox account (bedrock_id, Floodgate's UUID) and the
 * Java name it plays as (linked). During Floodgate's handshake the gate tells Floodgate to let that Xbox account in as
 * the Java name with its CRACKED UUID (the UUID the worlds use for every name): same inventory, position, XP, operator.
 *
 * Only from the local copy (the handshake must not wait for the app), only for the Xbox account the app has for the
 * name, only to a name whose UUID is the CRACKED one of the linked name. Anything else: no link, the player is
 * ".Gamertag" as before. Pure logic, no Floodgate types: the tests need no proxy.
 */
final class BedrockLinks {
    /** A Bedrock join that plays as a Java name. */
    record Link(String javaName, UUID javaUuid, UUID bedrockId) {}

    /** What a linked join may do, decided at Login from the local copy. */
    enum Admission { PLAY, SUSPENDED, NOT_ACTIVE, NO_LINK }

    private BedrockLinks() {
    }

    private static UUID uuid(String s) {
        try {
            return s == null ? null : UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * What a Bedrock join plays as: the link of its name in the local copy, if the name is active, the join comes from
     * the Xbox account the app has for it and the linked UUID is the CRACKED one of the linked name; null = itself.
     *
     * @param bedrock      the local copy's entry of the join's Floodgate name (".Gamertag"), null if unknown
     * @param floodgateId  Floodgate's UUID of the joining Xbox account
     */
    static Link forJoin(WhitelistCache.Entry bedrock, UUID floodgateId) {
        if (bedrock == null || floodgateId == null || !bedrock.active() || bedrock.linkedName() == null
                || !floodgateId.equals(uuid(bedrock.bedrockId()))) {
            return null;
        }
        UUID java = LinkTokens.crackedUuid(bedrock.linkedName());
        if (!java.equals(uuid(bedrock.linkedUuid()))) {
            return null;
        }
        return new Link(bedrock.linkedName(), java, floodgateId);
    }

    /**
     * A join that Floodgate let in as a Java name (linked), at Login: the link must still be the app's one (the local
     * copy may have changed since the handshake) and the Java name active.
     */
    static Admission admission(WhitelistCache.Entry bedrock, WhitelistCache.Entry java, UUID floodgateId,
                               String name, UUID uuid) {
        Link l = forJoin(bedrock, floodgateId);
        if (l == null || !l.javaName().equals(name) || !l.javaUuid().equals(uuid)) {
            return Admission.NO_LINK;
        }
        if (java == null) {
            return Admission.NOT_ACTIVE;
        }
        if (Api.SUSPENDED.equals(java.status())) {
            return Admission.SUSPENDED;
        }
        return java.active() && !java.name().startsWith(LinkCodes.BEDROCK_PREFIX) ? Admission.PLAY : Admission.NOT_ACTIVE;
    }

    /**
     * An unlinked Bedrock join whose name the app ties to another Xbox account: the gamertag was given up and taken
     * by someone else. That someone is not the player the name was approved for.
     */
    static boolean otherXbox(WhitelistCache.Entry bedrock, UUID floodgateId) {
        UUID known = bedrock == null ? null : uuid(bedrock.bedrockId());
        return known != null && !known.equals(floodgateId);
    }
}
