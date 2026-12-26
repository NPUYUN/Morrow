package com.mall4j.cloud.biz.service;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Frozen v1 file constraints. The UI's smaller limits are never used as server policy. */
public final class FilePolicy {
    public static final long MIB = 1024L * 1024L;
    private static final Set<String> IMAGES = Set.of("image/jpeg", "image/png", "image/webp");
    private static final Set<String> ALL_MIME = Set.of("image/jpeg", "image/png", "image/webp", "video/mp4", "application/pdf");
    private static final Set<String> PRIVATE_SCENES = Set.of("AFTERSALE", "AFTERSALE_INSPECTION", "SHOP_QUALIFICATION", "INVOICE");
    private static final Map<String, Long> SCENE_LIMITS = Map.of(
            "AVATAR", MIB,
            "PRODUCT", 10 * MIB,
            "REVIEW", 10 * MIB,
            "AFTERSALE", 10 * MIB,
            "AFTERSALE_INSPECTION", 50 * MIB,
            "SHOP_QUALIFICATION", 10 * MIB,
            "SHOP_BANNER", 10 * MIB,
            "INVOICE", 10 * MIB);

    private FilePolicy() { }

    public static long maxSize(String scene, String contentType) {
        String normalized = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (!SCENE_LIMITS.containsKey(scene) || !ALL_MIME.contains(normalized)) return 0;
        if ("AFTERSALE".equals(scene)) return Set.of("image/jpeg", "image/png", "video/mp4").contains(normalized) ? 10 * MIB : 0;
        if ("AFTERSALE_INSPECTION".equals(scene)) return "video/mp4".equals(normalized) ? 50 * MIB : IMAGES.contains(normalized) ? 10 * MIB : 0;
        if ("INVOICE".equals(scene)) return "application/pdf".equals(normalized) ? 10 * MIB : 0;
        if ("SHOP_QUALIFICATION".equals(scene)) return IMAGES.contains(normalized) || "application/pdf".equals(normalized) ? 10 * MIB : 0;
        return IMAGES.contains(normalized) ? SCENE_LIMITS.get(scene) : 0;
    }

    public static boolean isPrivate(String scene) { return PRIVATE_SCENES.contains(scene); }

    public static String sniff(byte[] head) {
        if (head == null) return null;
        if (head.length >= 3 && (head[0] & 255) == 0xff && (head[1] & 255) == 0xd8 && (head[2] & 255) == 0xff) return "image/jpeg";
        if (head.length >= 8 && (head[0] & 255) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G'
                && head[4] == 13 && head[5] == 10 && head[6] == 26 && head[7] == 10) return "image/png";
        if (head.length >= 12 && ascii(head, 0, "RIFF") && ascii(head, 8, "WEBP")) return "image/webp";
        if (head.length >= 5 && ascii(head, 0, "%PDF-")) return "application/pdf";
        if (head.length >= 12 && ascii(head, 4, "ftyp")) return "video/mp4";
        return null;
    }

    private static boolean ascii(byte[] value, int offset, String expected) {
        if (value.length < offset + expected.length()) return false;
        for (int i = 0; i < expected.length(); i++) if (value[offset + i] != (byte) expected.charAt(i)) return false;
        return true;
    }
}
