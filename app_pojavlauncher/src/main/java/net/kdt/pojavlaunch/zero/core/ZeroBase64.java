package net.kdt.pojavlaunch.zero.core;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;

/**
 * Pure-Java RFC 4648 Base64 / URL-safe Base64 codec supporting both Android API 21+
 * and local JVM tests cleanly without {@code java.util.Base64} (API 26+).
 */
public final class ZeroBase64 {

    private static final char[] STD_ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
    private static final char[] URL_ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray();

    private static final int[] DECODE_TABLE = new int[128];
    static {
        for (int i = 0; i < DECODE_TABLE.length; i++) DECODE_TABLE[i] = -1;
        for (int i = 0; i < STD_ALPHABET.length; i++) DECODE_TABLE[STD_ALPHABET[i]] = i;
        DECODE_TABLE['-'] = 62;
        DECODE_TABLE['_'] = 63;
    }

    private ZeroBase64() {}

    @NonNull
    public static String encode(@NonNull byte[] input) {
        return encodeInternal(input, STD_ALPHABET, true);
    }

    @NonNull
    public static String encodeUrlNoPad(@NonNull byte[] input) {
        return encodeInternal(input, URL_ALPHABET, false);
    }

    @NonNull
    public static byte[] decode(@Nullable String text) {
        if (text == null || text.isEmpty()) return new byte[0];
        String s = text.trim();
        byte[] out = new byte[(s.length() * 3) / 4];
        int outPos = 0;
        int acc = 0;
        int bits = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '=') break;
            if (c == '\r' || c == '\n' || c == ' ') continue;
            if (c >= 128 || DECODE_TABLE[c] < 0) {
                throw new IllegalArgumentException("Invalid Base64 character");
            }
            acc = (acc << 6) | DECODE_TABLE[c];
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out[outPos++] = (byte) ((acc >>> bits) & 0xFF);
            }
        }
        if (outPos == out.length) return out;
        byte[] trimmed = new byte[outPos];
        System.arraycopy(out, 0, trimmed, 0, outPos);
        return trimmed;
    }

    @NonNull
    private static String encodeInternal(@NonNull byte[] input, @NonNull char[] alphabet, boolean pad) {
        StringBuilder sb = new StringBuilder(((input.length + 2) / 3) * 4);
        int i = 0;
        while (i < input.length) {
            int b0 = input[i++] & 0xFF;
            boolean hasB1 = i < input.length;
            int b1 = hasB1 ? (input[i++] & 0xFF) : 0;
            boolean hasB2 = i < input.length;
            int b2 = hasB2 ? (input[i++] & 0xFF) : 0;

            int triple = (b0 << 16) | (b1 << 8) | b2;
            sb.append(alphabet[(triple >>> 18) & 0x3F]);
            sb.append(alphabet[(triple >>> 12) & 0x3F]);
            if (hasB1) sb.append(alphabet[(triple >>> 6) & 0x3F]);
            else if (pad) sb.append('=');
            if (hasB2) sb.append(alphabet[triple & 0x3F]);
            else if (pad) sb.append('=');
        }
        return sb.toString();
    }
}
