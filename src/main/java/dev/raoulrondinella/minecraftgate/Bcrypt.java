package dev.raoulrondinella.minecraftgate;

import java.util.regex.Pattern;

/**
 * Hash BCrypt dell'app ($2a$, $2b$ o $2y$, costo 04-31) nel formato di LibreLogin (algoritmo "BCrypt-2A"):
 * hash = "costo$hash31", salt = i 22 caratteri del sale. Le tre varianti danno gli stessi byte per password fino a
 * 72 byte, quindi si salvano tutte come 2a, l'unico BCrypt che LibreLogin sa verificare.
 */
public final class Bcrypt {
    private static final Pattern FORMAT = Pattern.compile("^\\$2[aby]\\$(0[4-9]|[12][0-9]|3[01])\\$[./A-Za-z0-9]{53}$");

    public record LibreLoginHash(String hash, String salt, String algo) {}

    private Bcrypt() {}

    public static boolean valid(String bcrypt) {
        return bcrypt != null && FORMAT.matcher(bcrypt).matches();
    }

    public static LibreLoginHash toLibreLogin(String bcrypt) {
        if (!valid(bcrypt)) {
            throw new IllegalArgumentException("hash BCrypt non valido");
        }
        String cost = bcrypt.substring(4, 6);
        String rest = bcrypt.substring(7);
        return new LibreLoginHash(cost + "$" + rest.substring(22), rest.substring(0, 22), "BCrypt-2A");
    }

    /** Il contrario, come CryptoUtil.rawBcryptFromHashed di LibreLogin (per i test). */
    public static String fromLibreLogin(LibreLoginHash h) {
        String[] split = h.hash().split("\\$");
        return "$" + h.algo().replace("BCrypt-", "").toLowerCase() + "$" + split[0] + "$" + h.salt() + split[1];
    }
}
