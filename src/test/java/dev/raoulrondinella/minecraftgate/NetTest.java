package dev.raoulrondinella.minecraftgate;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;

import static org.junit.jupiter.api.Assertions.*;

class NetTest {
    @Test
    void formaRidotta() throws Exception {
        assertEquals("203.0.113.0/24", Net.reduced(InetAddress.getByName("203.0.113.77")));
        assertEquals("2001:db8:abcd::/48", Net.reduced(InetAddress.getByName("2001:db8:abcd:12:3456::1")));
        byte[] mapped = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 255, (byte) 255, (byte) 203, 0, 113, 77};
        assertEquals("203.0.113.0/24", Net.reduced(InetAddress.getByAddress(mapped)));
    }

    @Test
    void chiaveDeiLimiti() throws Exception {
        assertEquals("203.0.113.77", Net.limitKey(InetAddress.getByName("203.0.113.77")));
        assertEquals("2001:db8:abcd:12::/64", Net.limitKey(InetAddress.getByName("2001:db8:abcd:12:3456::1")));
        assertEquals(Net.limitKey(InetAddress.getByName("2001:db8:abcd:12::1")),
                Net.limitKey(InetAddress.getByName("2001:db8:abcd:12::ffff")));
    }
}
