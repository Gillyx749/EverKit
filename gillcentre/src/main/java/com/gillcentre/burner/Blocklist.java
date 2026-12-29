package com.gillcentre.burner;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Known ad and tracker domains, stored as sorted 64-bit hashes to stay small and quick.
 * Plain Java on purpose: update-blocklist.ps1 runs main() on the PC to build the asset.
 */
final class Blocklist {
    private final long[] hashes;

    Blocklist(InputStream in) throws IOException {
        try (DataInputStream d = new DataInputStream(in)) {
            byte[] raw = new byte[d.readInt() * 8];
            d.readFully(raw);
            hashes = new long[raw.length / 8];
            ByteBuffer.wrap(raw).asLongBuffer().get(hashes);
        }
    }

    int size() { return hashes.length; }

    /** True if the host, or any domain it belongs to, is listed. */
    boolean contains(String host) {
        if (host == null) return false;
        String h = host.toLowerCase(Locale.ROOT);
        if (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        while (h.indexOf('.') > 0) {
            if (Arrays.binarySearch(hashes, hash(h)) >= 0) return true;
            h = h.substring(h.indexOf('.') + 1);
        }
        return false;
    }

    private static long hash(String s) { // FNV-1a
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) h = (h ^ s.charAt(i)) * 0x100000001b3L;
        return h;
    }

    /** Usage: Blocklist hosts.txt blocklist.bin */
    public static void main(String[] args) throws IOException {
        Set<String> hosts = new HashSet<>();
        for (String line : Files.readAllLines(Paths.get(args[0]))) {
            String[] p = line.trim().split("\\s+");
            if (p.length > 1 && p[0].equals("0.0.0.0") && p[1].matches(".*[a-zA-Z].*") && p[1].indexOf('.') > 0) hosts.add(p[1].toLowerCase(Locale.ROOT));
        }
        if (hosts.size() < 10000) throw new IOException("That does not look like a full blocklist");
        long[] out = hosts.stream().mapToLong(Blocklist::hash).sorted().distinct().toArray();
        try (DataOutputStream d = new DataOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(Paths.get(args[1]))))) {
            d.writeInt(out.length);
            for (long h : out) d.writeLong(h);
        }
        System.out.println(out.length + " domains");
    }
}
