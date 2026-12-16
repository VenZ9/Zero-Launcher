package net.kdt.pojavlaunch.yggdrasil;

import java.util.Locale;

public class LocalUuidUtils {
    private static String strFill(String str, char code, int length) {
        if (str.length() > length) {
            return str.substring(0, length);
        }
        StringBuilder sb = new StringBuilder(str);
        while (sb.length() < length) {
            sb.append(code);
        }
        return sb.substring(str.length()) + str;
    }

    private static String baseUuid(String name) {
        String lengthPart = strFill(Integer.toHexString(name.length()), '0', 16);
        String hashPart = strFill(Long.toHexString(name.hashCode() & 0xFFFFFFFFL), '0', 16);
        
        StringBuilder sb = new StringBuilder(32);
        sb.append(lengthPart.substring(0, 12));
        sb.append('3');
        sb.append(lengthPart.substring(13, 16));
        sb.append('9');
        sb.append(hashPart.substring(0, 15));
        return sb.toString();
    }

    /**
     * Offline player UUID, deterministic from the username.
     *
     * <p>Matches vanilla's {@code UUID.nameUUIDFromBytes("OfflinePlayer:" + name)}
     * in lowercase hex without dashes. The skin model is deliberately ignored:
     * encoding it here made the UUID change whenever slim/classic detection
     * flipped, which moved the player's UUID between launches (and worlds).</p>
     */
    public static String generateProfileId(String username, SkinModelType model) {
        return java.util.UUID.nameUUIDFromBytes(
                        ("OfflinePlayer:" + username).getBytes(java.nio.charset.StandardCharsets.UTF_8))
                .toString()
                .replace("-", "")
                .toLowerCase(Locale.ROOT);
    }

    public static String toFormattedUuid(String s) {
        if (s == null) return null;
        s = s.replace("-", "");
        if (s.length() != 32) return s;
        return s.substring(0, 8) + "-" +
               s.substring(8, 12) + "-" +
               s.substring(12, 16) + "-" +
               s.substring(16, 20) + "-" +
               s.substring(20);
    }
}
