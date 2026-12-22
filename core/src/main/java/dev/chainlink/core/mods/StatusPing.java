package dev.chainlink.core.mods;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Asks a Minecraft world for its server list answer, the same way the multiplayer menu does, and returns the raw
 * JSON. Minecraft's own ping drops fields it doesn't know, so it can't be used to read {@link StatusMods}.
 */
public final class StatusPing implements AutoCloseable {
    private static final int MAX_BYTES = StatusMods.MAX_STATUS * 3 + 16;
    private final Socket socket = new Socket();

    /**
     * Blocks until answered.
     *
     * @param host the address the player typed: e4mc uses it to find the right world
     * @param to   where to connect
     */
    public String ask(String host, int port, InetSocketAddress to, int protocol, int timeoutMs) throws IOException {
        socket.setSoTimeout(timeoutMs);
        socket.setTcpNoDelay(true);
        socket.connect(to, timeoutMs);
        ByteArrayOutputStream hello = new ByteArrayOutputStream();
        DataOutputStream h = new DataOutputStream(hello);
        varInt(h, 0); // handshake
        varInt(h, protocol);
        byte[] name = host.getBytes(StandardCharsets.UTF_8);
        varInt(h, name.length);
        h.write(name);
        h.writeShort(port);
        varInt(h, 1); // next: status
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(all);
        varInt(out, hello.size());
        hello.writeTo(out);
        varInt(out, 1);
        varInt(out, 0); // status request
        socket.getOutputStream().write(all.toByteArray());
        socket.getOutputStream().flush();

        DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(socket.getInputStream()));
        int length = varInt(in);
        if (length < 2 || length > MAX_BYTES) throw new IOException("Unexpected answer length");
        if (varInt(in) != 0) throw new IOException("Unexpected answer");
        int size = varInt(in);
        if (size < 0 || size > length) throw new IOException("Unexpected text length");
        byte[] text = new byte[size];
        in.readFully(text);
        return new String(text, StandardCharsets.UTF_8);
    }

    /** Also stops an {@link #ask} that is still waiting. */
    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // nothing left to do
        }
    }

    static void varInt(DataOutputStream out, int value) throws IOException {
        while ((value & ~0x7F) != 0) {
            out.writeByte((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        out.writeByte(value);
    }

    static int varInt(DataInputStream in) throws IOException {
        int value = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int b = in.readUnsignedByte();
            value |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) return value;
        }
        throw new IOException("Number too long");
    }
}
