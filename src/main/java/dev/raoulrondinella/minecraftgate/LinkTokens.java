package dev.raoulrondinella.minecraftgate;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signed game links, as published by minecraft-access (its README, "Game link"):
 * token = "v1." + base64url(payload) + "." + base64url(HMAC-SHA256(MC_LINK_KEY, "v1." + base64url(payload))),
 * payload = compact JSON {"n": name, "p": 1|0 (premium, checked by Mojang), "u": CRACKED uuid, "e": unix expiry,
 * "r": random}. base64url without padding; the key is the UTF-8 bytes of MC_LINK_KEY.
 */
public final class LinkTokens {
    private static final String PREFIX = "v1.";
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Token content. uuid is the CRACKED one (the worlds use it, for premium names too). */
    public record Claims(String name, boolean premium, UUID uuid, long expiresAt, String nonce) {}

    private final byte[] key;
    private final Clock clock;
    private final Duration ttl;

    public LinkTokens(String key, Duration ttl, Clock clock) {
        if (key == null || key.length() < 32) {
            throw new IllegalArgumentException("MC_LINK_KEY missing or too short (at least 32 characters)");
        }
        if (ttl.compareTo(Duration.ofMinutes(15)) > 0) {
            throw new IllegalArgumentException("links may not last more than 15 minutes");
        }
        this.key = key.getBytes(StandardCharsets.UTF_8);
        this.ttl = ttl;
        this.clock = clock;
    }

    public static UUID crackedUuid(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    public String issue(String name, boolean premium) {
        JsonObject o = new JsonObject();
        o.addProperty("n", name);
        o.addProperty("p", premium ? 1 : 0);
        o.addProperty("u", crackedUuid(name).toString());
        o.addProperty("e", clock.instant().plus(ttl).getEpochSecond());
        byte[] nonce = new byte[9];
        RANDOM.nextBytes(nonce);
        o.addProperty("r", B64.encodeToString(nonce));
        String signed = PREFIX + B64.encodeToString(o.toString().getBytes(StandardCharsets.UTF_8));
        return signed + "." + B64.encodeToString(mac(signed));
    }

    /** Checks signature, version, uuid and expiry. Used by the tests; the app has its own copy (read_link_token). */
    public Optional<Claims> verify(String token) {
        if (token == null || !token.startsWith(PREFIX)) {
            return Optional.empty();
        }
        int dot = token.lastIndexOf('.');
        if (dot <= PREFIX.length() || token.indexOf('.', PREFIX.length()) != dot) {
            return Optional.empty();
        }
        String signed = token.substring(0, dot);
        byte[] sig;
        try {
            sig = B64D.decode(token.substring(dot + 1));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (!MessageDigest.isEqual(sig, mac(signed))) {
            return Optional.empty();
        }
        try {
            JsonObject o = JsonParser.parseString(new String(B64D.decode(signed.substring(PREFIX.length())),
                    StandardCharsets.UTF_8)).getAsJsonObject();
            String name = o.get("n").getAsString();
            UUID u = UUID.fromString(o.get("u").getAsString());
            long exp = o.get("e").getAsLong();
            if (!u.equals(crackedUuid(name)) || clock.instant().getEpochSecond() >= exp) {
                return Optional.empty();
            }
            return Optional.of(new Claims(name, o.get("p").getAsInt() == 1, u, exp, o.get("r").getAsString()));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private byte[] mac(String signed) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key, "HmacSHA256"));
            return m.doFinal(signed.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
