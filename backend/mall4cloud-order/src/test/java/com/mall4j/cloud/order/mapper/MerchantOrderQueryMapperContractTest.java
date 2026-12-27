package com.mall4j.cloud.order.mapper;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class MerchantOrderQueryMapperContractTest {
    @Test
    void countAndRowsShareOwnerStatusTimeKeywordAndDeletionFiltersWithoutItemJoin() throws Exception {
        String xml;
        try (var stream = getClass().getClassLoader().getResourceAsStream("mapper/MerchantOrderQueryMapper.xml")) {
            assertNotNull(stream);
            xml = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertTrue(xml.contains("<sql id=\"orderFilters\">"));
        assertEquals(2, occurrences(xml, "<include refid=\"orderFilters\"/>"));
        assertTrue(xml.contains("o.shop_id = #{criteria.shopId}"));
        assertTrue(xml.contains("o.delete_status IN (0, 2)"));
        assertTrue(xml.contains("o.status = #{criteria.status}"));
        assertTrue(xml.contains("o.create_time &gt;= #{criteria.startsAt}"));
        assertTrue(xml.contains("o.create_time &lt;= #{criteria.endsAt}"));
        assertTrue(xml.contains("EXISTS ("));
        assertTrue(xml.contains("oi.spu_name LIKE CONCAT('%', #{criteria.keyword}, '%')"));
        assertTrue(xml.contains("oa.order_addr_id = o.order_addr_id"));
        assertTrue(xml.contains("oa.mobile = #{criteria.recipientPhone}"));
        assertTrue(xml.contains("oa.mobile LIKE CONCAT('%', #{criteria.recipientPhone}, '%')"));
        assertTrue(xml.contains("ORDER BY o.create_time DESC, o.order_id DESC"));
        assertFalse(xml.contains("JOIN order_item oi ON"), "paging query must not multiply orders by item rows");
    }

    private int occurrences(String text, String needle) {
        int count = 0, from = 0;
        while ((from = text.indexOf(needle, from)) >= 0) { count++; from += needle.length(); }
        return count;
    }
}
