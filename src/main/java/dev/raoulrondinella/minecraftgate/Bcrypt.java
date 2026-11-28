package dev.raoulrondinella.minecraftgate;

import java.util.regex.Pattern;

/**
 * BCrypt hash from the app ($2a$, $2b$ or $2y$, cost 04-31) in LibreLogin's format (algorithm "BCrypt-2A"):
 * hash = "cost$hash31", salt = the 22 salt characters. The three variants give the same bytes for passwords up to
 * 72 bytes, so they are all stored as 2a, the only BCrypt LibreLogin can verify.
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
            throw new IllegalArgumentException("invalid BCrypt hash");
        }
        String cost = bcrypt.substring(4, 6);
        String rest = bcrypt.substring(7);
        return new LibreLoginHash(cost + "$" + rest.substring(22), rest.substring(0, 22), "BCrypt-2A");
    }

    /** The reverse, like LibreLogin's CryptoUtil.rawBcryptFromHashed (for tests). */
    public static String fromLibreLogin(LibreLoginHash h) {
        String[] split = h.hash().split("\\$");
        return "$" + h.algo().replace("BCrypt-", "").toLowerCase() + "$" + split[0] + "$" + h.salt() + split[1];
    }
}
