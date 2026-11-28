package dev.raoulrondinella.minecraftgate;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;

/** Addresses: reduced form for logs and the app (IPv4 /24, IPv6 /48) and key for the limits (full IPv4, IPv6 /64). */
public final class Net {
    private Net() {}

    public static String reduced(InetAddress a) {
        a = unmap(a);
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            return (b[0] & 0xff) + "." + (b[1] & 0xff) + "." + (b[2] & 0xff) + ".0/24";
        }
        return prefix(b, 6) + "::/48";
    }

    public static String limitKey(InetAddress a) {
        a = unmap(a);
        if (a instanceof Inet4Address) {
            return a.getHostAddress();
        }
        return prefix(a.getAddress(), 8) + "::/64";
    }

    private static String prefix(byte[] b, int bytes) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < bytes; i += 2) {
            if (i > 0) {
                s.append(':');
            }
            s.append(Integer.toHexString(((b[i] & 0xff) << 8) | (b[i + 1] & 0xff)));
        }
        return s.toString();
    }

    private static InetAddress unmap(InetAddress a) {
        if (a instanceof Inet6Address) {
            byte[] b = a.getAddress();
            boolean mapped = true;
            for (int i = 0; i < 10; i++) {
                mapped &= b[i] == 0;
            }
            if (mapped && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) {
                try {
                    return InetAddress.getByAddress(new byte[] {b[12], b[13], b[14], b[15]});
                } catch (UnknownHostException e) {
                    return a;
                }
            }
        }
        return a;
    }
}
