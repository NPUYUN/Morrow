package com.mall4j.cloud.multishop.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.LocalDateTime;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

public class StorefrontContentServiceTest {
    public static LocalDateTime utc(int precision) {
        return LocalDateTime.of(2026, 12, 12, 12, 0);
    }

    @Test void clientBannersRequireAPublicFileTitleAndActiveSchedule() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE ALIAS UTC_TIMESTAMP FOR 'com.mall4j.cloud.multishop.service.StorefrontContentServiceTest.utc'");
        jdbc.execute("""
                CREATE TABLE index_img(img_id BIGINT PRIMARY KEY, shop_id BIGINT DEFAULT 0, img_type INT DEFAULT 0,
                  status INT DEFAULT 1, position VARCHAR(16) DEFAULT 'HERO', title VARCHAR(100) DEFAULT '主图',
                  img_url VARCHAR(200) DEFAULT 'https://images.example/banner.jpg', file_id BIGINT DEFAULT 20,
                  starts_at TIMESTAMP DEFAULT '2026-12-12 12:00:00', ends_at TIMESTAMP DEFAULT '2026-12-13 12:00:00',
                  seq INT DEFAULT 1, version INT DEFAULT 1)
                """);
        jdbc.update("INSERT INTO index_img(img_id) VALUES (1)");
        jdbc.update("INSERT INTO index_img(img_id,file_id) VALUES (2,NULL)");
        jdbc.update("INSERT INTO index_img(img_id,starts_at,ends_at) VALUES (3,NULL,NULL),(4,'2026-12-11 00:00:00','2026-12-12 12:00:00')");
        jdbc.update("INSERT INTO index_img(img_id,title) VALUES (5,' ')");
        jdbc.update("INSERT INTO index_img(img_id,position) VALUES (6,'FLOOR')");
        var service = new StorefrontContentService(jdbc, null, null, null, null, null, null, null);
        var hero = service.publicBanners(0, "MINI", "HERO");
        assertEquals(1, hero.size());
        assertEquals("1", hero.get(0).get("imgId"));
        assertEquals("20", hero.get(0).get("fileId"));
        assertEquals("2026-12-12T12:00:00Z", hero.get(0).get("startsAt"));
        assertEquals(2, service.publicBanners(0, "MINI", null).size());
        assertTrue(service.publicBanners(0, "WEB", null).isEmpty());
    }
}
