package com.mall4j.cloud.platform.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.platform.mapper.SysConfigMapper;
import com.mall4j.cloud.platform.model.SysConfig;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Explicitly published, whitelisted configuration. Missing legal facts never become demo defaults. */
@Service
public class PublicSiteConfigService {
    private final SysConfigMapper configs;
    private final ObjectMapper json;
    @org.springframework.beans.factory.annotation.Autowired private NoticeService notices;
    private static final Set<String> TYPES = Set.of("TERMS", "PRIVACY", "SHOP_RULES");

    public PublicSiteConfigService(SysConfigMapper configs, ObjectMapper json) {
        this.configs = configs;
        this.json = json;
    }

    public SiteConfig siteConfig() {
        Map<String,String> settings = settings();
        LegalDocument terms = document("TERMS", settings);
        LegalDocument privacy = document("PRIVACY", settings);
        String legacy = settings.get("site.publicConfig");
        JsonNode site = legacy == null ? json.createObjectNode() : object(legacy);
        if (legacy != null && (site.size() != 4 || !site.has("siteName") || !site.has("logoUrl")
                || !site.has("customerService") || !site.has("notices") || !site.path("notices").isArray()
                || !site.path("notices").isEmpty())) throw unavailable();
        // Canonical fields are the management write contract. Existing legacy publications remain
        // a fallback; a damaged or unsupported existing publication is never silently replaced.
        String name = siteText(settings, site, "site.name", "siteName", 100);
        String logo = siteText(settings, site, "site.logoUrl", "logoUrl", 2048);
        if (!publicUrl(logo)) throw unavailable();
        return new SiteConfig(name, logo, terms.version(), privacy.version(),
                siteText(settings, site, "site.customerService", "customerService", 200), Instant.now().toString(), notices.visible());
    }

    public LegalDocument document(String type) {
        if (type == null || !TYPES.contains(type)) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "type", "不支持的文档类型");
        }
        return document(type, settings());
    }

    /** Registration checks the same published TERMS fact as the public document, bypassing legacy mixed-type caches. */
    public String registrationAgreementVersion() { return document("TERMS", settings()).version(); }

    private LegalDocument document(String type, Map<String,String> settings) {
        JsonNode doc = object(settings.get("site.document." + type));
        if (doc.size() != 5 || !type.equals(text(doc, "type", 32))) throw unavailable();
        String version = text(doc, "version", 32);
        String expected = settings.get("site." + ("TERMS".equals(type) ? "agreementVersion" : "privacyVersion"));
        if (!"SHOP_RULES".equals(type) && !version.equals(expected)) throw unavailable();
        String effectiveAt = text(doc, "effectiveAt", 35);
        try {
            if (OffsetDateTime.parse(effectiveAt).toInstant().isAfter(Instant.now())) throw unavailable();
        } catch (java.time.format.DateTimeParseException invalidTime) { throw unavailable(); }
        return new LegalDocument(type, version, text(doc, "title", 100), text(doc, "content", 100000), effectiveAt);
    }

    private Map<String,String> settings() {
        try {
            List<SysConfig> rows = configs.listPublicRegistrationSettings();
            if (rows == null) throw unavailable();
            Map<String,String> values = new HashMap<>();
            for (SysConfig row : rows) {
                if (row == null || row.getParamKey() == null || row.getParamValue() == null
                        || values.putIfAbsent(row.getParamKey(), row.getParamValue()) != null) throw unavailable();
            }
            return values;
        } catch (ApiV1Exception exception) { throw exception; }
        catch (RuntimeException exception) { throw unavailable(); }
    }

    private JsonNode object(String value) {
        try {
            if (value == null || value.length() > 110000) throw unavailable();
            JsonNode result = json.readTree(value);
            if (!result.isObject()) throw unavailable();
            return result;
        } catch (ApiV1Exception exception) { throw exception; }
        catch (Exception exception) { throw unavailable(); }
    }

    private String text(JsonNode value, String field, int maxLength) {
        JsonNode text = value.path(field);
        if (!text.isTextual() || text.asText().isBlank() || text.asText().length() > maxLength) throw unavailable();
        return text.asText();
    }

    private String siteText(Map<String,String> settings, JsonNode legacy, String key, String field, int maxLength) {
        String value = settings.get(key);
        if (value == null || value.isEmpty()) return text(legacy, field, maxLength);
        if (value.isBlank() || value.length() > maxLength || !value.equals(value.trim())
                || value.chars().anyMatch(Character::isISOControl)) throw unavailable();
        return value;
    }

    private boolean publicUrl(String value) {
        try {
            URI uri = URI.create(value);
            if (uri.getHost() == null || uri.getUserInfo() != null) return false;
            if ("https".equalsIgnoreCase(uri.getScheme())) return true;
            return "http".equalsIgnoreCase(uri.getScheme()) && Set.of("localhost", "127.0.0.1", "[::1]", "::1").contains(uri.getHost());
        } catch (IllegalArgumentException invalidUrl) { return false; }
    }

    private ApiV1Exception unavailable() { return ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    public record SiteConfig(String siteName, String logoUrl, String agreementVersion, String privacyVersion,
                             String customerService, String serverTime, List<Object> notices) { }
    public record LegalDocument(String type, String version, String title, String content, String effectiveAt) { }
}
