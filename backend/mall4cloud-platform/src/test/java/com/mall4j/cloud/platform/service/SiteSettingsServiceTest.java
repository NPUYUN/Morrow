package com.mall4j.cloud.platform.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.core.io.ClassPathResource;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import com.mall4j.cloud.platform.mapper.SysConfigMapper;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SiteSettingsServiceTest {
    private JdbcTemplate jdbc;
    private SiteSettingsService service;
    private final ObjectMapper json = new ObjectMapper();
    @BeforeEach void setup() {
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:"+ UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE sys_config(param_key VARCHAR(50) PRIMARY KEY,param_value CLOB,remark VARCHAR(500),version INT NOT NULL DEFAULT 1,settings_updated_at TIMESTAMP)");
        row("site.name","Morrow"); row("site.logoUrl","https://example.test/logo.png");
        row("site.customerService","Local test support"); row("site.agreementVersion","v1"); row("site.privacyVersion","v1");
        row("site.publicConfig","{\"siteName\":\"Morrow\",\"logoUrl\":\"https://example.test/logo.png\",\"customerService\":\"Local test support\",\"notices\":[]}");
        row("site.document.TERMS","{\"type\":\"TERMS\",\"version\":\"v1\",\"title\":\"Synthetic terms\",\"content\":\"Test terms only\",\"effectiveAt\":\"2026-01-01T00:00:00Z\"}");
        row("payment.secret","DO_NOT_EXPOSE");
        service = new SiteSettingsService(jdbc,json);
        identity(2,null);
    }
    @AfterEach void clean() { AuthUserContext.clean(); }

    @Test void editsUseVersionCasAndUpdatePublishedSiteAtomically() throws Exception {
        service.save(new SiteSettingsService.Input("site.name","Updated Morrow","Test description",1));
        assertEquals("Updated Morrow",service.get("site.name").value());
        assertEquals(2,service.get("site.name").version());
        JsonNode publicSite = json.readTree(jdbc.queryForObject("SELECT param_value FROM sys_config WHERE param_key='site.publicConfig'",String.class));
        assertEquals("Updated Morrow",publicSite.path("siteName").asText());
        assertTrue(publicSite.path("notices").isEmpty());
        assertTrue(Instant.parse(service.get("site.name").updatedAt()).isBefore(Instant.now().plusSeconds(1)));
        rejected("VERSION_CONFLICT", () -> service.save(new SiteSettingsService.Input("site.name","Stale",null,1)));
        assertEquals("Updated Morrow",service.get("site.name").value());
        assertEquals(2,jdbc.queryForObject("SELECT version FROM sys_config WHERE param_key='site.publicConfig'",Integer.class));
    }
    @Test void onlyFivePublicSettingsAreReadableAndWritable() {
        assertEquals(5,service.page(1,20,null).getTotal());
        assertEquals(1,service.page(1,20,null).getPageNum());
        assertEquals(20,service.page(1,20,null).getPageSize());
        rejected("VALIDATION_FAILED", () -> service.page(501,20,null));
        assertTrue(service.page(1,20,null).getList().stream().noneMatch(row -> row.value().contains("DO_NOT_EXPOSE")));
        rejected("CONFIG_KEY_FORBIDDEN", () -> service.get("payment.secret"));
        rejected("CONFIG_KEY_FORBIDDEN", () -> service.get(null));
        rejected("CONFIG_KEY_FORBIDDEN", () -> service.save(new SiteSettingsService.Input("payment.secret","stolen",null,1)));
        rejected("VALIDATION_FAILED", () -> service.save(new SiteSettingsService.Input("site.logoUrl","https://user:pass@example.test/logo",null,1)));
        rejected("VALIDATION_FAILED", () -> service.save(new SiteSettingsService.Input("site.logoUrl","http://example.test/logo",null,1)));
        rejected("VALIDATION_FAILED", () -> service.save(new SiteSettingsService.Input("site.name","x".repeat(101),null,1)));
    }
    @Test void unpublishedAgreementVersionCannotBreakRegistrationAgreement() {
        rejected("RESOURCE_CONFLICT", () -> service.save(new SiteSettingsService.Input("site.agreementVersion","v2",null,1)));
        assertEquals("v1",service.get("site.agreementVersion").value());
        assertEquals(1,service.get("site.agreementVersion").version());
        service.save(new SiteSettingsService.Input("site.agreementVersion","v1","Retain published version",1));
        assertEquals(2,service.get("site.agreementVersion").version());
    }
    @Test void wrongIdentityAndPlatformTenantCannotReadOrWrite() {
        for (int type : new int[] {0,1}) {
            identity(type,type==1?50L:null);
            rejected("FORBIDDEN", () -> service.page(1,20,null));
            rejected("FORBIDDEN", () -> service.save(new SiteSettingsService.Input("site.name","Unsafe",null,1)));
        }
        identity(2,50L);
        rejected("FORBIDDEN", () -> service.get("site.name"));
    }

    @Test void freshDeploymentPublishesCanonicalFieldsOnlyAfterAllRealLegalFactsExist() throws Exception {
        jdbc.update("DELETE FROM sys_config WHERE param_key<>'payment.secret'");
        for (String key : java.util.List.of("site.name","site.logoUrl","site.customerService","site.agreementVersion","site.privacyVersion")) row(key,"");
        PublicSiteConfigService publicSite = publicSite();
        rejected("SERVICE_UNAVAILABLE", publicSite::siteConfig);
        service.save(new SiteSettingsService.Input("site.name","Explicit storefront",null,1));
        rejected("SERVICE_UNAVAILABLE", publicSite::siteConfig);
        service.save(new SiteSettingsService.Input("site.logoUrl","https://example.test/explicit.png",null,1));
        rejected("SERVICE_UNAVAILABLE", publicSite::siteConfig);
        service.save(new SiteSettingsService.Input("site.customerService","Explicit support contact",null,1));
        // Complete storefront metadata alone never fabricates published legal documents.
        rejected("SERVICE_UNAVAILABLE", publicSite::siteConfig);
        row("site.document.TERMS",legal("TERMS"));
        row("site.document.PRIVACY",legal("PRIVACY"));
        rejected("SERVICE_UNAVAILABLE", publicSite::siteConfig);
        service.save(new SiteSettingsService.Input("site.agreementVersion","v1",null,1));
        rejected("SERVICE_UNAVAILABLE", publicSite::siteConfig);
        service.save(new SiteSettingsService.Input("site.privacyVersion","v1",null,1));
        var published = publicSite.siteConfig();
        assertEquals("Explicit storefront",published.siteName());
        assertEquals("https://example.test/explicit.png",published.logoUrl());
        assertEquals("Explicit support contact",published.customerService());
        assertEquals("v1",published.agreementVersion());
        assertEquals("v1",published.privacyVersion());
        assertTrue(published.notices().isEmpty());
        assertFalse(json.writeValueAsString(published).contains("DO_NOT_EXPOSE"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_config WHERE param_key='site.publicConfig'",Integer.class));
    }

    @Test void legacyFallbackAndCanonicalPrecedenceNeverHideBadPublicationOrLeakSecrets() throws Exception {
        row("site.document.PRIVACY",legal("PRIVACY"));
        PublicSiteConfigService publicSite=publicSite();
        jdbc.update("UPDATE sys_config SET param_value='' WHERE param_key IN('site.name','site.logoUrl','site.customerService')");
        assertEquals("Morrow",publicSite.siteConfig().siteName());
        jdbc.update("UPDATE sys_config SET param_value='Canonical storefront' WHERE param_key='site.name'");
        assertEquals("Canonical storefront",publicSite.siteConfig().siteName());
        // A non-empty invalid canonical field cannot silently fall back to a different published value.
        jdbc.update("UPDATE sys_config SET param_value='javascript:unsafe' WHERE param_key='site.logoUrl'");
        rejected("SERVICE_UNAVAILABLE",publicSite::siteConfig);
        jdbc.update("UPDATE sys_config SET param_value='https://example.test/canonical.png' WHERE param_key='site.logoUrl'");
        assertEquals("https://example.test/canonical.png",publicSite.siteConfig().logoUrl());
        jdbc.update("UPDATE sys_config SET param_value='malformed publication' WHERE param_key='site.publicConfig'");
        rejected("SERVICE_UNAVAILABLE",publicSite::siteConfig);
        rejected("RESOURCE_CONFLICT", () -> service.save(new SiteSettingsService.Input("site.name","Do not overwrite",null,1)));
        assertEquals("Canonical storefront",service.get("site.name").value());
        assertEquals(1,service.get("site.name").version());
        assertEquals("malformed publication",jdbc.queryForObject("SELECT param_value FROM sys_config WHERE param_key='site.publicConfig'",String.class));
        assertTrue(publicMapper().listPublicRegistrationSettings().stream().noneMatch(row -> row.getParamKey().equals("payment.secret")));
    }

    private PublicSiteConfigService publicSite() throws Exception { var service=new PublicSiteConfigService(publicMapper(),json);var notices=org.mockito.Mockito.mock(NoticeService.class);org.mockito.Mockito.when(notices.visible()).thenReturn(java.util.List.of());org.springframework.test.util.ReflectionTestUtils.setField(service,"notices",notices);return service; }
    private SysConfigMapper publicMapper() throws Exception {
        SqlSessionFactoryBean factory = new SqlSessionFactoryBean();
        factory.setDataSource(jdbc.getDataSource());
        factory.setMapperLocations(new ClassPathResource("mapper/SysConfigMapper.xml"));
        return new SqlSessionTemplate(factory.getObject()).getMapper(SysConfigMapper.class);
    }
    private String legal(String type) {
        return "{\"type\":\""+type+"\",\"version\":\"v1\",\"title\":\"Synthetic test document\",\"content\":\"Synthetic terms for tests only\",\"effectiveAt\":\"2026-01-01T00:00:00Z\"}";
    }
    private void row(String key, String value) { jdbc.update("INSERT INTO sys_config(param_key,param_value) VALUES(?,?)",key,value); }
    private void identity(int type, Long tenant) {
        UserInfoInTokenBO identity=new UserInfoInTokenBO();identity.setUserId(8001L);identity.setSysType(type);identity.setTenantId(tenant);AuthUserContext.set(identity);
    }
    private void rejected(String code,org.junit.jupiter.api.function.Executable action) {
        assertEquals(code,assertThrows(ApiV1Exception.class,action).getCode());
    }
}
