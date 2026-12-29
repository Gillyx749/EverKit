package com.gillcentre;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Makes QR codes, and holds the rules that reading them needs too. */
final class Qr {
    // For each version, by error correction level: L, M, Q, H
    static final int[][] CHECKS = {
            {0, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28, 28, 28, 30, 30, 26, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30},
            {0, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26, 26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28},
            {0, 13, 22, 18, 26, 18, 24, 18, 22, 20, 24, 28, 26, 24, 20, 30, 24, 28, 28, 26, 30, 28, 30, 30, 30, 30, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30},
            {0, 17, 28, 22, 16, 22, 28, 26, 26, 24, 28, 24, 28, 22, 24, 24, 30, 28, 28, 26, 28, 30, 24, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30}};
    static final int[][] BLOCKS = {
            {0, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8, 8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 24, 25},
            {0, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49},
            {0, 1, 1, 2, 2, 4, 4, 6, 6, 8, 8, 8, 10, 12, 16, 12, 17, 16, 18, 21, 20, 23, 23, 25, 27, 29, 34, 34, 35, 38, 40, 43, 45, 48, 51, 53, 56, 59, 62, 65, 68},
            {0, 1, 1, 2, 4, 4, 4, 5, 6, 8, 8, 11, 11, 16, 16, 18, 16, 19, 21, 25, 25, 25, 34, 30, 32, 35, 37, 40, 42, 45, 48, 51, 54, 57, 60, 63, 66, 70, 74, 77, 81}};
    static final int[] LEVEL_BITS = {1, 0, 3, 2};
    static final int[] EXP = new int[512], LOG = new int[256];
    static {
        for (int i = 0, x = 1; i < 255; i++) {
            EXP[i] = EXP[i + 255] = x;
            LOG[x] = i;
            x <<= 1;
            if (x > 255) x ^= 0x11D;
        }
    }

    static int times(int a, int b) { return a == 0 || b == 0 ? 0 : EXP[LOG[a] + LOG[b]]; }

    static int size(int version) { return version * 4 + 17; }

    /** How many whole bytes fit in a version, checks included. */
    static int bytes(int version) {
        int bits = (16 * version + 128) * version + 64;
        if (version > 1) {
            int n = version / 7 + 2;
            bits -= (25 * n - 10) * n - 55;
            if (version > 6) bits -= 36;
        }
        return bits / 8;
    }

    static int data(int version, int level) { return bytes(version) - CHECKS[level][version] * BLOCKS[level][version]; }

    static int[] alignments(int version) {
        if (version == 1) return new int[0];
        int n = version / 7 + 2, step = (version * 8 + n * 3 + 5) / (n * 4 - 4) * 2;
        int[] at = new int[n];
        at[0] = 6;
        for (int i = n - 1, p = size(version) - 7; i > 0; i--, p -= step) at[i] = p;
        return at;
    }

    static boolean masked(int mask, int x, int y) {
        switch (mask) {
            case 0: return (x + y) % 2 == 0;
            case 1: return y % 2 == 0;
            case 2: return x % 3 == 0;
            case 3: return (x + y) % 3 == 0;
            case 4: return (x / 3 + y / 2) % 2 == 0;
            case 5: return x * y % 2 + x * y % 3 == 0;
            case 6: return (x * y % 2 + x * y % 3) % 2 == 0;
            default: return ((x + y) % 2 + x * y % 3) % 2 == 0;
        }
    }

    static int formatBits(int level, int mask) {
        int d = LEVEL_BITS[level] << 3 | mask, r = d;
        for (int i = 0; i < 10; i++) r = r << 1 ^ (r >> 9) * 0x537;
        return (d << 10 | r) ^ 0x5412;
    }

    static int versionBits(int version) {
        int r = version;
        for (int i = 0; i < 12; i++) r = r << 1 ^ (r >> 11) * 0x1F25;
        return version << 12 | r;
    }

    /** Where each of the 15 format bits sits: two copies, as x then y. */
    static int[] formatPlace(int bit, boolean second, int n) {
        if (second) return bit < 8 ? new int[]{n - 1 - bit, 8} : new int[]{8, n - 15 + bit};
        if (bit < 6) return new int[]{8, bit};
        if (bit < 8) return new int[]{8, bit + 1};
        return bit == 8 ? new int[]{7, 8} : new int[]{14 - bit, 8};
    }

    /** The fixed parts: squares, timing lines and where the format goes. used marks every fixed place. */
    static boolean[][] frame(int version, boolean[][] used) {
        int n = size(version);
        boolean[][] m = new boolean[n][n];
        for (int i = 0; i < n; i++) {
            m[6][i] = m[i][6] = i % 2 == 0;
            used[6][i] = used[i][6] = true;
        }
        for (int[] c : new int[][]{{3, 3}, {n - 4, 3}, {3, n - 4}}) for (int dy = -4; dy <= 4; dy++) for (int dx = -4; dx <= 4; dx++) {
            int x = c[0] + dx, y = c[1] + dy, d = Math.max(Math.abs(dx), Math.abs(dy));
            if (x < 0 || y < 0 || x >= n || y >= n) continue;
            m[y][x] = d != 2 && d != 4;
            used[y][x] = true;
        }
        int[] a = alignments(version);
        for (int i = 0; i < a.length; i++) for (int k = 0; k < a.length; k++) {
            if (i == 0 && k == 0 || i == 0 && k == a.length - 1 || i == a.length - 1 && k == 0) continue;
            for (int dy = -2; dy <= 2; dy++) for (int dx = -2; dx <= 2; dx++) {
                m[a[i] + dy][a[k] + dx] = Math.max(Math.abs(dx), Math.abs(dy)) != 1;
                used[a[i] + dy][a[k] + dx] = true;
            }
        }
        for (int i = 0; i < 15; i++) for (int s = 0; s < 2; s++) {
            int[] p = formatPlace(i, s == 1, n);
            used[p[1]][p[0]] = true;
        }
        m[n - 8][8] = used[n - 8][8] = true;
        if (version > 6) for (int i = 0, bits = versionBits(version); i < 18; i++) {
            int x = n - 11 + i % 3, y = i / 3;
            m[y][x] = m[x][y] = (bits >> i & 1) == 1;
            used[y][x] = used[x][y] = true;
        }
        return m;
    }

    interface Spot { void at(int x, int y); }

    /** Visits the free places in the order the data goes. */
    static void walk(boolean[][] used, Spot spot) {
        int n = used.length;
        for (int right = n - 1; right > 0; right -= 2) {
            if (right == 6) right = 5;
            for (int i = 0; i < n; i++) for (int k = 0; k < 2; k++) {
                int x = right - k, y = (right + 1 & 2) == 0 ? n - 1 - i : i;
                if (!used[y][x]) spot.at(x, y);
            }
        }
    }

    static int[] checks(int[] data, int count) {
        int[] g = new int[count];
        g[count - 1] = 1;
        for (int i = 0, root = 1; i < count; i++, root = times(root, 2)) for (int k = 0; k < count; k++) g[k] = times(g[k], root) ^ (k + 1 < count ? g[k + 1] : 0);
        int[] r = new int[count];
        for (int d : data) {
            int f = d ^ r[0];
            System.arraycopy(r, 1, r, 0, count - 1);
            r[count - 1] = 0;
            for (int i = 0; i < count; i++) r[i] ^= times(g[i], f);
        }
        return r;
    }

    /** The most bytes of text a code can hold. */
    static final int MOST = data(40, 0) - 3;

    /** True is dark. Null if the text is too long. */
    static boolean[][] make(String text) {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        for (int level = 1; level >= 0; level--) for (int v = 1; v <= 40; v++) {
            int head = 4 + (v < 10 ? 8 : 16);
            if (head + b.length * 8 <= data(v, level) * 8) return make(b, v, level);
        }
        return null;
    }

    static boolean[][] make(byte[] b, int version, int level) {
        int[] all = new int[data(version, level)];
        int[] at = {0};
        java.util.function.IntBinaryOperator add = (value, bits) -> {
            for (int i = bits - 1; i >= 0; i--, at[0]++) if ((value >> i & 1) == 1) all[at[0] / 8] |= 128 >> at[0] % 8;
            return 0;
        };
        add.applyAsInt(4, 4);
        add.applyAsInt(b.length, version < 10 ? 8 : 16);
        for (byte x : b) add.applyAsInt(x & 255, 8);
        for (int i = (at[0] + Math.min(4, all.length * 8 - at[0]) + 7) / 8, k = 0; i < all.length; i++, k++) all[i] = k % 2 == 0 ? 0xEC : 0x11;
        return make(all, version, level);
    }

    static boolean[][] make(int[] all, int version, int level) {
        int blocks = BLOCKS[level][version], count = CHECKS[level][version], total = bytes(version), small = blocks - total % blocks, each = total / blocks - count;
        int[][] data = new int[blocks][], check = new int[blocks][];
        for (int i = 0, from = 0; i < blocks; i++) {
            int len = each + (i < small ? 0 : 1);
            data[i] = Arrays.copyOfRange(all, from, from += len);
            check[i] = checks(data[i], count);
        }
        int[] out = new int[total];
        int k = 0;
        for (int i = 0; i <= each; i++) for (int[] d : data) if (i < d.length) out[k++] = d[i];
        for (int i = 0; i < count; i++) for (int[] c : check) out[k++] = c[i];

        int n = size(version);
        boolean[][] used = new boolean[n][n], frame = frame(version, used), best = null;
        int lowest = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            boolean[][] m = new boolean[n][];
            for (int y = 0; y < n; y++) m[y] = frame[y].clone();
            int[] at = {0};
            int chosen = mask;
            walk(used, (x, y) -> {
                boolean bit = at[0] < out.length * 8 && (out[at[0] / 8] >> 7 - at[0] % 8 & 1) == 1;
                at[0]++;
                m[y][x] = bit ^ masked(chosen, x, y);
            });
            int f = formatBits(level, mask);
            for (int i = 0; i < 15; i++) for (int s = 0; s < 2; s++) {
                int[] p = formatPlace(i, s == 1, n);
                m[p[1]][p[0]] = (f >> i & 1) == 1;
            }
            int score = penalty(m);
            if (score < lowest) { lowest = score; best = m; }
        }
        return best;
    }

    /** Lower is easier for scanners: no long runs, big blocks or shapes like the corner squares. */
    private static int penalty(boolean[][] m) {
        int n = m.length, score = 0, dark = 0;
        for (int way = 0; way < 2; way++) for (int a = 0; a < n; a++) {
            int run = 0, recent = 0;
            boolean last = false;
            for (int b = 0; b < n; b++) {
                boolean v = way == 0 ? m[a][b] : m[b][a];
                run = b > 0 && v == last ? run + 1 : 1;
                last = v;
                if (run == 5) score += 3; else if (run > 5) score++;
                recent = (recent << 1 | (v ? 1 : 0)) & 0x7FF;
                if (b >= 10 && (recent == 0x5D0 || recent == 0x05D)) score += 40;
                if (way == 0 && v) dark++;
                if (way == 0 && a > 0 && b > 0 && v == m[a - 1][b] && v == m[a][b - 1] && v == m[a - 1][b - 1]) score += 3;
            }
        }
        return score + Math.abs(dark * 20 - n * n * 10) / (n * n) * 10;
    }
}
