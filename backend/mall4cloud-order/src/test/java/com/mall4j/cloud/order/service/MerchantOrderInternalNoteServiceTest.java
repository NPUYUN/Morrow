package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.order.dto.merchant.MerchantOrderInternalNoteInput;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MerchantOrderInternalNoteServiceTest {
    private JdbcTemplate jdbc;
    private MerchantOrderInternalNoteService service;
    private UserInfoInTokenBO identity;

    @BeforeEach
    void setUp() {
        var source = new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE ALIAS UTC_TIMESTAMP FOR 'com.mall4j.cloud.order.service.MerchantMessageTestSqlFunctions.utcTimestamp'");
        jdbc.execute("CREATE TABLE `order` (order_id BIGINT PRIMARY KEY, shop_id BIGINT NOT NULL, delete_status INT NOT NULL)");
        jdbc.execute("CREATE TABLE order_merchant_internal_note (order_id BIGINT PRIMARY KEY, shop_id BIGINT NOT NULL, "
                + "note VARCHAR(1000) NOT NULL, version INT NOT NULL, updated_by BIGINT NOT NULL, "
                + "created_at TIMESTAMP NOT NULL, updated_at TIMESTAMP NOT NULL)");
        jdbc.update("INSERT INTO `order` VALUES(91,7,0),(92,8,0)");

        identity = new UserInfoInTokenBO();
        identity.setUserId(7001L);
        identity.setSysType(1);
        identity.setTenantId(7L);
        MerchantOrderQueryService merchantOrders = mock(MerchantOrderQueryService.class);
        when(merchantOrders.requireMerchantShop(identity)).thenReturn(7L);
        service = new MerchantOrderInternalNoteService(jdbc, merchantOrders);
    }

    @Test
    void createsReadsAndUpdatesAStoreOnlyNoteWithCompareAndSetVersion() {
        var initial = service.read(identity, "91");
        assertEquals("", initial.note());
        assertEquals(0, initial.version());
        assertNull(initial.updatedAt());

        var created = service.save(identity, "91", input(0, "仅商家可见的跟进记录🙂"));
        assertEquals("仅商家可见的跟进记录🙂", created.note());
        assertEquals(1, created.version());
        assertNotNull(created.updatedAt());
        assertTrue(created.updatedAt().endsWith("Z"));
        jdbc.update("UPDATE order_merchant_internal_note SET updated_at='2026-12-31 23:59:00.123' WHERE order_id=91");
        assertEquals("2026-12-31T23:59:00.123Z", service.read(identity, "91").updatedAt());

        var updated = service.save(identity, "91", input(1, "已联系买家"));
        assertEquals("已联系买家", updated.note());
        assertEquals(2, updated.version());

        ApiV1Exception stale = assertThrows(ApiV1Exception.class,
                () -> service.save(identity, "91", input(1, "旧页面内容")));
        assertEquals("VERSION_CONFLICT", stale.getCode());
        assertEquals("已联系买家", service.read(identity, "91").note());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM order_merchant_internal_note", Integer.class));
    }

    @Test
    void rejectsForeignMissingAndMalformedOrdersWithoutWritingNotes() {
        ApiV1Exception foreign = assertThrows(ApiV1Exception.class,
                () -> service.save(identity, "92", input(0, "不应写入")));
        assertEquals("FORBIDDEN", foreign.getCode());

        ApiV1Exception missing = assertThrows(ApiV1Exception.class,
                () -> service.read(identity, "93"));
        assertEquals("NOT_FOUND", missing.getCode());

        ApiV1Exception malformed = assertThrows(ApiV1Exception.class,
                () -> service.read(identity, "00091"));
        assertEquals("VALIDATION_FAILED", malformed.getCode());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM order_merchant_internal_note", Integer.class));
    }

    @Test
    void validatesVersionAndUnicodeCodePointLength() {
        MerchantOrderInternalNoteInput missingVersion = new MerchantOrderInternalNoteInput();
        missingVersion.setNote("不能默认变成创建版本");
        ApiV1Exception absent = assertThrows(ApiV1Exception.class,
                () -> service.save(identity, "91", missingVersion));
        assertEquals("VALIDATION_FAILED", absent.getCode());

        ApiV1Exception tooLong = assertThrows(ApiV1Exception.class,
                () -> service.save(identity, "91", input(0, "🙂".repeat(1001))));
        assertEquals("VALIDATION_FAILED", tooLong.getCode());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM order_merchant_internal_note", Integer.class));
    }

    private MerchantOrderInternalNoteInput input(Integer version, String note) {
        MerchantOrderInternalNoteInput input = new MerchantOrderInternalNoteInput();
        input.setVersion(version);
        input.setNote(note);
        return input;
    }
}
