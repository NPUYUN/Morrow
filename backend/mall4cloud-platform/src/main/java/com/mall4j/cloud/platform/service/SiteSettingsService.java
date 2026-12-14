package com.mall4j.cloud.platform.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.platform.dto.StrictSettingVersionDeserializer;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.cache.constant.ConfigCacheNames;
import com.mall4j.cloud.common.database.vo.PageVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/** Editable public storefront settings, deliberately separate from infrastructure secrets. */
@Service
public class SiteSettingsService {
    private static final List<String> KEYS = List.of("site.name", "site.logoUrl", "site.customerService",
            "site.agreementVersion", "site.privacyVersion");
    private static final Map<String, String> PUBLIC_FIELDS = Map.of("site.name", "siteName",
            "site.logoUrl", "logoUrl", "site.customerService", "customerService");
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public SiteSettingsService(JdbcTemplate jdbc, ObjectMapper json) { this.jdbc = jdbc; this.json = json; }
    public record Input(String key, String value, String description,
                        @JsonDeserialize(using = StrictSettingVersionDeserializer.class) Integer version) { }
    public record View(String key, String value, String description, int version, String updatedAt) { }
    public static class SettingsPage extends PageVO<View> {
        private final int pageNum;
        private final int pageSize;
        public SettingsPage(int pageNum, int pageSize) { this.pageNum = pageNum; this.pageSize = pageSize; }
        public int getPageNum() { return pageNum; }
        public int getPageSize() { return pageSize; }
    }

    public SettingsPage page(int pageNum, int pageSize, String keyword) {
        identity();
        if (pageNum < 1 || pageNum > 500 || pageSize < 1 || pageSize > 100)
            throw rejected("VALIDATION_FAILED");
        if (keyword != null && keyword.length() > 100) throw rejected("VALIDATION_FAILED");
        List<View> rows = jdbc.query("SELECT * FROM sys_config WHERE param_key IN (?,?,?,?,?) ORDER BY param_key", this::view,
                KEYS.toArray()).stream().filter(row -> keyword == null || row.key().contains(keyword)).toList();
        SettingsPage page = new SettingsPage(pageNum, pageSize);
        page.setTotal((long) rows.size());
        page.setPages((rows.size() + pageSize - 1) / pageSize);
        int start = Math.min(rows.size(), (pageNum - 1) * pageSize);
        page.setList(rows.subList(start, Math.min(rows.size(), start + pageSize)));
        return page;
    }
    public View get(String key) {
        identity();
        key(key);
        return jdbc.query("SELECT * FROM sys_config WHERE param_key=?", this::view, key)
                .stream().findFirst().orElseThrow(() -> rejected("NOT_FOUND"));
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = ConfigCacheNames.SYS_CONFIG, allEntries = true),
            @CacheEvict(cacheNames = ConfigCacheNames.SYS_CONFIG_OBJECT, allEntries = true)
    })
    public void save(Input input) {
        identity();
        if (input == null) throw rejected("VALIDATION_FAILED");
        key(input.key());
        validate(input);
        // Lock the legacy public document first, serializing simultaneous edits to different site fields.
        List<String> publicValues = jdbc.query("SELECT param_value FROM sys_config WHERE param_key='site.publicConfig' FOR UPDATE",
                (row, index) -> row.getString(1));
        List<View> current = jdbc.query("SELECT * FROM sys_config WHERE param_key=? FOR UPDATE", this::view, input.key());
        if (current.isEmpty()) throw rejected("NOT_FOUND");
        if (current.get(0).version() != input.version()) throw rejected("VERSION_CONFLICT");
        if (input.key().endsWith("Version")) validatePublishedVersion(input.key(), input.value());
        if (PUBLIC_FIELDS.containsKey(input.key()) && !publicValues.isEmpty()) {
            ObjectNode site;
            try {
                JsonNode document = json.readTree(publicValues.get(0));
                if (!(document instanceof ObjectNode object) || object.size() != 4
                        || !object.path("notices").isArray() || !object.path("notices").isEmpty()
                        || !object.has("siteName") || !object.has("logoUrl") || !object.has("customerService"))
                    throw rejected("RESOURCE_CONFLICT");
                site = object;
            } catch (ApiV1Exception exception) { throw exception; }
            catch (Exception exception) { throw rejected("RESOURCE_CONFLICT"); }
            site.put(PUBLIC_FIELDS.get(input.key()), input.value());
            jdbc.update("UPDATE sys_config SET param_value=?,version=version+1,settings_updated_at=? WHERE param_key='site.publicConfig'",
                    site.toString(), LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC));
        }
        if (jdbc.update("UPDATE sys_config SET param_value=?,remark=?,version=version+1,settings_updated_at=? WHERE param_key=? AND version=?",
                input.value(), input.description(), LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC),
                input.key(), input.version()) != 1) throw rejected("VERSION_CONFLICT");
    }

    private void validatePublishedVersion(String key, String version) {
        String type = "site.agreementVersion".equals(key) ? "TERMS" : "PRIVACY";
        List<String> documents = jdbc.query("SELECT param_value FROM sys_config WHERE param_key=? FOR UPDATE",
                (row, index) -> row.getString(1), "site.document." + type);
        try {
            if (documents.size() != 1) throw legalVersionConflict();
            JsonNode document = json.readTree(documents.get(0));
            if (!document.isObject() || document.size() != 5
                    || !version.equals(document.path("version").asText()) || !type.equals(document.path("type").asText())
                    || !document.path("title").isTextual() || document.path("title").asText().isBlank()
                    || document.path("title").asText().length() > 100
                    || !document.path("content").isTextual() || document.path("content").asText().isBlank()
                    || document.path("content").asText().length() > 100000
                    || OffsetDateTime.parse(document.path("effectiveAt").asText()).toInstant().isAfter(Instant.now()))
                throw legalVersionConflict();
        } catch (ApiV1Exception exception) { throw exception; }
        catch (Exception exception) { throw legalVersionConflict(); }
    }
    private void validate(Input input) {
        String value = input.value();
        if (input.version() == null || input.version() < 1 || value == null || value.isBlank()
                || value.chars().anyMatch(Character::isISOControl) || !value.equals(value.trim())
                || input.description() != null && (input.description().length() > 500
                || input.description().chars().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r')))
            throw rejected("VALIDATION_FAILED");
        int maximum = switch (input.key()) {
            case "site.name" -> 100;
            case "site.logoUrl" -> 2048;
            case "site.customerService" -> 200;
            default -> 32;
        };
        if (value.length() > maximum || input.key().endsWith("Version") && !value.matches("[A-Za-z0-9.-]{1,32}"))
            throw rejected("VALIDATION_FAILED");
        if ("site.logoUrl".equals(input.key())) {
            try {
                URI uri = URI.create(value);
                if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null)
                    throw rejected("VALIDATION_FAILED");
            } catch (IllegalArgumentException invalid) { throw rejected("VALIDATION_FAILED"); }
        }
    }
    private View view(ResultSet row, int index) throws SQLException {
        LocalDateTime timestamp = row.getObject("settings_updated_at", LocalDateTime.class);
        return new View(row.getString("param_key"), row.getString("param_value"), row.getString("remark"),
                row.getInt("version"), timestamp == null ? null : timestamp.toInstant(ZoneOffset.UTC).toString());
    }
    private void key(String key) { if (key == null || !KEYS.contains(key)) throw rejected("CONFIG_KEY_FORBIDDEN"); }
    private void identity() {
        UserInfoInTokenBO identity = AuthUserContext.get();
        if (identity == null || identity.getUserId() == null || identity.getUserId() < 1
                || !Integer.valueOf(2).equals(identity.getSysType())
                || identity.getTenantId() != null && identity.getTenantId() != 0L) throw rejected("FORBIDDEN");
    }
    private ApiV1Exception rejected(String code) { return ApiV1Exception.rejected(code); }
    private ApiV1Exception legalVersionConflict() {
        return ApiV1Exception.fieldError("RESOURCE_CONFLICT", "value", "协议版本必须与已发布且已生效的对应协议文档一致");
    }
}
