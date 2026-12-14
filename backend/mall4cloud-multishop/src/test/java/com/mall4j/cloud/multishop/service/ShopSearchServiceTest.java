package com.mall4j.cloud.multishop.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.multishop.mapper.ShopSearchMapper;
import com.mall4j.cloud.multishop.vo.ShopHeadInfoVO;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ShopSearchServiceTest {
    private ShopSearchService service;
    @BeforeEach void database() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE shop_detail(shop_id BIGINT PRIMARY KEY,shop_name VARCHAR(50),shop_logo VARCHAR(2048),intro VARCHAR(200),shop_status INT)");
        jdbc.update("INSERT INTO shop_detail VALUES(0,'平台','https://images.example/platform.png','',1),(1,'公开店铺','https://images.example/logo.png','介绍',1),(2,'停业店铺','https://images.example/closed.png','',0),(3,'删除店铺','https://images.example/deleted.png','',-1),(4,'公开%店铺','private-key','',1),(5,'公开_店铺','http://user:password@images.example/logo.png','',1)");
        jdbc.execute("ALTER TABLE shop_detail ADD COLUMN onboarding_pending INT DEFAULT 0");
        jdbc.update("INSERT INTO shop_detail VALUES(6,'待开通店铺','https://images.example/pending.png','待开通',0,1)");
        jdbc.execute("CREATE TABLE morrow_shop_settings(shop_id BIGINT PRIMARY KEY,description VARCHAR(500))");
        jdbc.update("INSERT INTO morrow_shop_settings VALUES(1,'完整店铺介绍')");
        var config = new MybatisConfiguration(); config.setMapUnderscoreToCamelCase(true); config.addMapper(ShopSearchMapper.class);
        var factory = new MybatisSqlSessionFactoryBean(); factory.setDataSource(source); factory.setConfiguration(config);
        service = new ShopSearchService(new SqlSessionTemplate(factory.getObject()).getMapper(ShopSearchMapper.class));
    }
    @Test void rowsAndCountExcludeClosedDeletedAndPlatformShops() {
        var page = service.page(null, 1, 2); assertEquals(3, page.total()); assertEquals(2, page.pages());
        assertEquals(java.util.List.of("1", "4"), page.list().stream().map(row -> row.shopId()).toList());
        assertEquals("https://images.example/logo.png", page.list().get(0).logoUrl()); assertNull(page.list().get(1).logoUrl());
        assertEquals("5", service.page(null, 2, 2).list().get(0).shopId());
        assertTrue(service.page("停业", 1, 20).list().isEmpty());
    }
    @Test void searchTreatsPercentAndUnderscoreLiterallyAndNeverExposesCredentialsOrStorageKeys() {
        assertEquals("4", service.page("%", 1, 20).list().get(0).shopId());
        var row = service.page("_", 1, 20).list().get(0); assertEquals("5", row.shopId()); assertNull(row.logoUrl());
        assertEquals(0, service.page("' OR 1=1 --", 1, 20).total());
    }
    @Test void paginationAndEmptyKeywordAreValidatedBeforeQuery() {
        for (int[] page : new int[][]{{0,20},{501,20},{1,0},{1,101}})
            assertEquals("VALIDATION_FAILED", assertThrows(ApiV1Exception.class, () -> service.page(null,page[0],page[1])).getCode());
        assertThrows(ApiV1Exception.class, () -> service.page("  ",1,20));
        assertThrows(ApiV1Exception.class, () -> service.page("x".repeat(101),1,20));
    }
    @Test void publicHeaderContainsOnlyContractFieldsAndUsesAuthoritativeStatus() throws Exception {
        var open = service.header(1);
        assertEquals("OPEN", open.businessStatus());
        assertEquals("完整店铺介绍", open.description());
        assertEquals("https://images.example/logo.png", open.logoUrl());
        var closed = service.header(2);
        assertEquals("CLOSED", closed.businessStatus());
        assertNull(closed.logoUrl());
        assertEquals("NOT_OPEN", service.header(6).businessStatus());
        assertEquals("NOT_FOUND", assertThrows(ApiV1Exception.class, () -> service.header(3)).getCode());
        assertEquals("VALIDATION_FAILED", assertThrows(ApiV1Exception.class, () -> service.header(0)).getCode());

        var json = new ObjectMapper();
        var data = json.valueToTree(new ShopHeadInfoVO(service.header(4),
                List.of(Map.of("code", "INVOICE_REQUEST", "label", "支持发票申请", "icon", "check"))));
        assertEquals(json.readTree("""
                {"shopId":"4","shopName":"公开%店铺","logoUrl":null,"description":"","businessStatus":"OPEN",
                 "categories":[],"banners":[],"notice":"","serviceContact":"",
                 "servicePromises":[{"code":"INVOICE_REQUEST","label":"支持发票申请","icon":"check"}]}
                """), data);
    }
}
