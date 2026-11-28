package dev.raoulrondinella.minecraftgate.runtime;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Minecraft RCON to a running world (minecraft-&lt;world&gt;:25575 on the internal network), for operator changes and
 * saves before a backup. Only fixed commands from the plugin: never passwords or free text from players.
 */
public final class Rcon {
    private static final int LOGIN = 3;
    private static final int COMMAND = 2;

    private Rcon() {}

    public static String command(String host, int port, String password, String command) throws IOException {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), 3000);
            s.setSoTimeout(10000);
            OutputStream out = s.getOutputStream();
            DataInputStream in = new DataInputStream(s.getInputStream());
            send(out, 1, LOGIN, password);
            if (read(in).id() == -1) {
                throw new IOException("rcon: password rejected");
            }
            send(out, 2, COMMAND, command);
            return read(in).body();
        }
    }

    private record Packet(int id, int type, String body) {}

    private static void send(OutputStream out, int id, int type, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ByteBuffer buf = ByteBuffer.allocate(14 + b.length).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(10 + b.length).putInt(id).putInt(type).put(b).put((byte) 0).put((byte) 0);
        out.write(buf.array());
        out.flush();
    }

    private static Packet read(DataInputStream in) throws IOException {
        byte[] head = new byte[4];
        in.readFully(head);
        int len = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).getInt();
        if (len < 10 || len > 1 << 20) {
            throw new IOException("rcon: invalid packet");
        }
        byte[] rest = new byte[len];
        in.readFully(rest);
        ByteBuffer b = ByteBuffer.wrap(rest).order(ByteOrder.LITTLE_ENDIAN);
        int id = b.getInt();
        int type = b.getInt();
        return new Packet(id, type, new String(rest, 8, len - 10, StandardCharsets.UTF_8));
    }
}
