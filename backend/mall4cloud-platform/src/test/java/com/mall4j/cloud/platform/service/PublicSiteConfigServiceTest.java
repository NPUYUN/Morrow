package com.mall4j.cloud.platform.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.platform.mapper.SysConfigMapper;
import com.mall4j.cloud.platform.model.SysConfig;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PublicSiteConfigServiceTest {
    @Test void publishedWhitelistMatchesTheRegistrationVersionAndDoesNotExposePrivateConfiguration() {
        SysConfigMapper mapper = mock(SysConfigMapper.class);
        when(mapper.listPublicRegistrationSettings()).thenReturn(published());
        var service = new PublicSiteConfigService(mapper, new ObjectMapper());
        var notices=mock(NoticeService.class);when(notices.visible()).thenReturn(List.of());org.springframework.test.util.ReflectionTestUtils.setField(service,"notices",notices);
        assertEquals("test-2026-12", service.registrationAgreementVersion());
        assertEquals(service.document("TERMS").version(), service.siteConfig().agreementVersion());
        assertEquals("Morrow test only", service.siteConfig().siteName());
        assertTrue(service.siteConfig().notices().isEmpty());
        verify(mapper, never()).queryByKey(anyString());
    }

    @Test void versionWithoutAPublishedDocumentCannotOpenRegistration() {
        SysConfigMapper mapper = mock(SysConfigMapper.class);
        when(mapper.listPublicRegistrationSettings()).thenReturn(List.of(row("site.agreementVersion", "test-2026-12")));
        assertEquals("SERVICE_UNAVAILABLE", assertThrows(ApiV1Exception.class,
                () -> new PublicSiteConfigService(mapper, new ObjectMapper()).registrationAgreementVersion()).getCode());
    }

    @Test void futureMismatchedOrEmptyDocumentsFailClosed() {
        for (String payload : List.of(document("TERMS", "other-version", "2026-01-01T00:00:00Z"),
                document("TERMS", "test-2026-12", "2999-01-01T00:00:00Z"), "{}")) {
            var values = new ArrayList<>(published());
            values.removeIf(row -> row.getParamKey().equals("site.document.TERMS"));
            values.add(row("site.document.TERMS", payload));
            SysConfigMapper mapper = mock(SysConfigMapper.class);
            when(mapper.listPublicRegistrationSettings()).thenReturn(values);
            assertEquals("SERVICE_UNAVAILABLE", assertThrows(ApiV1Exception.class,
                    () -> new PublicSiteConfigService(mapper, new ObjectMapper()).registrationAgreementVersion()).getCode());
        }
    }

    @Test void arbitraryDocumentKeysCannotReadSecrets() {
        SysConfigMapper mapper = mock(SysConfigMapper.class);
        var service = new PublicSiteConfigService(mapper, new ObjectMapper());
        for (String type : new String[] {null, "INVALID", "payment.secret", "terms", "TERMS "}) {
            ApiV1Exception invalid = assertThrows(ApiV1Exception.class, () -> service.document(type));
            assertEquals("VALIDATION_FAILED", invalid.getCode());
            assertEquals(1, invalid.getFieldErrors().size());
            assertEquals("type", invalid.getFieldErrors().get(0).field());
        }
        verifyNoInteractions(mapper);
    }

    private static List<SysConfig> published() {
        return List.of(row("site.publicConfig", "{\"siteName\":\"Morrow test only\",\"logoUrl\":\"https://example.test/logo.png\",\"customerService\":\"Test support\",\"notices\":[]}"),
                row("site.agreementVersion", "test-2026-12"), row("site.privacyVersion", "test-2026-12"),
                row("site.document.TERMS", document("TERMS", "test-2026-12", "2026-01-01T00:00:00Z")),
                row("site.document.PRIVACY", document("PRIVACY", "test-2026-12", "2026-01-01T00:00:00Z")));
    }
    private static String document(String type, String version, String date) {
        return "{\"type\":\""+type+"\",\"version\":\""+version+"\",\"title\":\"Synthetic test document\",\"content\":\"Synthetic test content, not production terms.\",\"effectiveAt\":\""+date+"\"}";
    }
    private static SysConfig row(String key, String value) {
        SysConfig row = new SysConfig(); row.setParamKey(key); row.setParamValue(value); return row;
    }
}
