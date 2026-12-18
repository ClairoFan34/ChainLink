package dev.chainlink.discord;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;

import java.nio.charset.StandardCharsets;

/** Small helpers for the SDK's one-pointer handle structs and length-prefixed strings. */
final class Handles {
    private Handles() {}

    /** Storage for one handle struct ({@code { void* opaque; }}), zeroed. */
    static Memory newHandle() {
        Memory m = new Memory(Native.POINTER_SIZE);
        m.clear();
        return m;
    }

    /** Copies element {@code i} of a handle array into its own storage. */
    static Memory copyElement(Pointer array, long i) {
        Memory m = newHandle();
        m.setPointer(0, array.getPointer(i * Native.POINTER_SIZE));
        return m;
    }

    /** A string we pass in. The returned struct keeps the bytes alive while it is reachable. */
    static DiscordNative.DString.ByValue in(String s) {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        DiscordNative.DString.ByValue d = new DiscordNative.DString.ByValue();
        Memory m = new Memory(Math.max(1, bytes.length));
        m.write(0, bytes, 0, bytes.length);
        d.ptr = m;
        d.size = new DiscordNative.SizeT(bytes.length);
        return d;
    }

    /** Reads a string the SDK handed us and frees it. */
    static String take(DiscordNative lib, DiscordNative.DString d) {
        if (d == null || d.ptr == null) return "";
        try {
            long n = d.size.longValue();
            return n <= 0 ? "" : new String(d.ptr.getByteArray(0, (int) Math.min(n, 1 << 20)), StandardCharsets.UTF_8);
        } finally {
            lib.Discord_Free(d.ptr);
            d.ptr = null;
        }
    }
}
