package com.mall4j.cloud.order.mapper;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class ConsumerOrderQueryMapperContractTest {
    @Test
    void countAndRowsShareTheOwnerDeletedStatusAndNameFiltersWithoutJoinDuplication() throws IOException {
        String xml;
        try (var stream = getClass().getClassLoader().getResourceAsStream("mapper/ConsumerOrderQueryMapper.xml")) {
            assertNotNull(stream);
            xml = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertEquals(2, occurrences(xml, "<include refid=\"ownedOrderFilters\"/>"));
        assertTrue(xml.contains("o.user_id = #{criteria.userId}"));
        assertTrue(xml.contains("o.delete_status = 0"));
        assertTrue(xml.contains("o.status = #{criteria.status}"));
        assertTrue(xml.contains("o.order_id = #{criteria.orderId}"));
        assertTrue(xml.contains("AND EXISTS ("));
        assertTrue(xml.contains("oi.spu_name LIKE CONCAT('%', #{criteria.spuName}, '%')"));
        assertTrue(xml.contains("ORDER BY o.create_time DESC, o.order_id DESC"));
        assertTrue(xml.contains("LIMIT #{criteria.offset}, #{criteria.pageSize}"));
    }

    private int occurrences(String text, String token) {
        int count = 0;
        for (int from = 0; (from = text.indexOf(token, from)) >= 0; from += token.length()) count++;
        return count;
    }
}
