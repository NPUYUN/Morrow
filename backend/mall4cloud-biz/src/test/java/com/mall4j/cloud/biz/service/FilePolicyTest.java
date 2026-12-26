package com.mall4j.cloud.biz.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class FilePolicyTest {
    @Test
    void appliesSceneSpecificLimitsInsteadOfTheBrowserImageLimit() {
        assertEquals(10L * FilePolicy.MIB, FilePolicy.maxSize("AFTERSALE", "video/mp4"));
        assertEquals(10L * FilePolicy.MIB, FilePolicy.maxSize("AFTERSALE", "image/jpeg"));
        assertEquals(0, FilePolicy.maxSize("AFTERSALE", "image/webp"));
        assertEquals(10L * FilePolicy.MIB, FilePolicy.maxSize("AFTERSALE_INSPECTION", "image/webp"));
        assertEquals(50L * FilePolicy.MIB, FilePolicy.maxSize("AFTERSALE_INSPECTION", "video/mp4"));
        assertEquals(0, FilePolicy.maxSize("INVOICE", "image/png"));
        assertEquals(FilePolicy.MIB, FilePolicy.maxSize("AVATAR", "image/webp"));
        assertEquals(0, FilePolicy.maxSize("UNKNOWN", "image/jpeg"));
    }

    @Test
    void identifiesContentFromMagicBytesRatherThanFilenameOrDeclaredMime() {
        assertEquals("image/jpeg", FilePolicy.sniff(new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff}));
        assertEquals("application/pdf", FilePolicy.sniff("%PDF-1".getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        assertEquals("video/mp4", FilePolicy.sniff(new byte[] {0, 0, 0, 20, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'}));
        assertNull(FilePolicy.sniff("not an image".getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
    }
}
