package dev.chainlink.core.mods;

import dev.chainlink.core.mods.ModSet.Mod;
import dev.chainlink.core.mods.ModSet.Need;
import org.junit.jupiter.api.Test;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class StatusModsTest {
    private static final String STATUS = "{\"description\":\"Angel's world\",\"isModded\":true}";
    private static final ModSet MODS = new ModSet(List.of(new Mod("create", "Create", "6", Need.TO_JOIN, "create")));

    @Test
    void addAndRead() {
        String s = StatusMods.add(STATUS, MODS.encode());
        assertTrue(s.startsWith(STATUS.substring(0, STATUS.length() - 1)));
        assertEquals("6", StatusMods.read(s).orElseThrow().get("create").orElseThrow().version());
    }

    @Test
    void worldsWithoutTheField() {
        assertTrue(StatusMods.read(STATUS).isEmpty());
        assertTrue(StatusMods.read(null).isEmpty());
        // A world's name can't pass for the field: its quotes are escaped.
        assertTrue(StatusMods.read("{\"description\":\"\\\"chainlinkMods\\\":\\\"" + MODS.encode() + "\\\"\"}").isEmpty());
    }

    @Test
    void leftOutWhenItDoesNotFit() {
        assertEquals(STATUS, StatusMods.add(STATUS, "1:" + "A".repeat(StatusMods.MAX_STATUS)));
        assertEquals("", StatusMods.add("", MODS.encode()));
        assertNull(StatusMods.add(null, MODS.encode()));
    }

    @Test
    void pingReadsTheRawAnswer() throws Exception {
        String answer = StatusMods.add(STATUS, MODS.encode());
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress()); StatusPing ping = new StatusPing()) {
            CompletableFuture<String> asked = CompletableFuture.supplyAsync(() -> serve(server, answer));
            String got = ping.ask("happy-fox.eu.e4mc.link", 25565,
                    new InetSocketAddress(server.getInetAddress(), server.getLocalPort()), 767, 3000);
            assertEquals(answer, got);
            assertEquals("767 happy-fox.eu.e4mc.link 25565 1", asked.get());
        }
    }

    @Test
    void closingStopsAWaitingPing() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            StatusPing ping = new StatusPing();
            CompletableFuture<Boolean> failed = CompletableFuture.supplyAsync(() -> {
                try {
                    ping.ask("x.e4mc.link", 25565, new InetSocketAddress(server.getInetAddress(), server.getLocalPort()), 767, 20_000);
                    return false;
                } catch (IOException e) {
                    return true;
                }
            });
            server.accept();
            ping.close();
            assertTrue(failed.get(5, java.util.concurrent.TimeUnit.SECONDS));
        }
    }

    private static String serve(ServerSocket server, String answer) {
        try (var s = server.accept()) {
            DataInputStream in = new DataInputStream(s.getInputStream());
            StatusPing.varInt(in); // length
            assertEquals(0, StatusPing.varInt(in));
            int protocol = StatusPing.varInt(in);
            byte[] host = new byte[StatusPing.varInt(in)];
            in.readFully(host);
            int port = in.readUnsignedShort();
            int next = StatusPing.varInt(in);
            assertEquals(1, StatusPing.varInt(in));
            assertEquals(0, StatusPing.varInt(in));
            byte[] text = answer.getBytes(StandardCharsets.UTF_8);
            var body = new java.io.ByteArrayOutputStream();
            DataOutputStream b = new DataOutputStream(body);
            StatusPing.varInt(b, 0);
            StatusPing.varInt(b, text.length);
            b.write(text);
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            StatusPing.varInt(out, body.size());
            body.writeTo(out);
            out.flush();
            return protocol + " " + new String(host, StandardCharsets.UTF_8) + " " + port + " " + next;
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
