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
 * Link firmati per le richieste di accesso: {@code <payload>.<firma>}, entrambi base64url senza padding.
 * payload = JSON {v, name, premium, uuid, premium_uuid?, exp, nonce}; firma = HMAC-SHA256(chiave, payload in base64url).
 * La chiave e' MC_LINK_KEY (byte UTF-8 della stringa), la stessa dell'app minecraft-access che verifica.
 */
public final class LinkTokens {
    public static final int VERSION = 1;
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Contenuto del token. premiumUuid e' l'UUID Mojang (solo premium), uuid quello con cui si gioca nei mondi. */
    public record Claims(String name, boolean premium, UUID uuid, UUID premiumUuid, long expiresAt, String nonce) {}

    private final byte[] key;
    private final Clock clock;
    private final Duration ttl;

    public LinkTokens(String key, Duration ttl, Clock clock) {
        if (key == null || key.length() < 32) {
            throw new IllegalArgumentException("MC_LINK_KEY mancante o corta (almeno 32 caratteri)");
        }
        this.key = key.getBytes(StandardCharsets.UTF_8);
        this.ttl = ttl;
        this.clock = clock;
    }

    public String issue(String name, boolean premium, UUID uuid, UUID premiumUuid) {
        JsonObject o = new JsonObject();
        o.addProperty("v", VERSION);
        o.addProperty("name", name);
        o.addProperty("premium", premium);
        o.addProperty("uuid", uuid.toString());
        if (premiumUuid != null) {
            o.addProperty("premium_uuid", premiumUuid.toString());
        }
        o.addProperty("exp", clock.instant().plus(ttl).getEpochSecond());
        byte[] nonce = new byte[9];
        RANDOM.nextBytes(nonce);
        o.addProperty("nonce", B64.encodeToString(nonce));
        String payload = B64.encodeToString(o.toString().getBytes(StandardCharsets.UTF_8));
        return payload + "." + B64.encodeToString(mac(payload));
    }

    /** Verifica firma, versione e scadenza. Serve ai test e come riferimento per l'app. */
    public Optional<Claims> verify(String token) {
        if (token == null) {
            return Optional.empty();
        }
        int dot = token.indexOf('.');
        if (dot <= 0 || dot != token.lastIndexOf('.')) {
            return Optional.empty();
        }
        String payload = token.substring(0, dot);
        byte[] sig;
        try {
            sig = B64D.decode(token.substring(dot + 1));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (!MessageDigest.isEqual(sig, mac(payload))) {
            return Optional.empty();
        }
        try {
            JsonObject o = JsonParser.parseString(new String(B64D.decode(payload), StandardCharsets.UTF_8)).getAsJsonObject();
            if (o.get("v").getAsInt() != VERSION) {
                return Optional.empty();
            }
            long exp = o.get("exp").getAsLong();
            if (clock.instant().getEpochSecond() >= exp) {
                return Optional.empty();
            }
            UUID pu = o.has("premium_uuid") ? UUID.fromString(o.get("premium_uuid").getAsString()) : null;
            return Optional.of(new Claims(o.get("name").getAsString(), o.get("premium").getAsBoolean(),
                    UUID.fromString(o.get("uuid").getAsString()), pu, exp, o.get("nonce").getAsString()));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private byte[] mac(String payload) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key, "HmacSHA256"));
            return m.doFinal(payload.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
