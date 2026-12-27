package com.mall4j.cloud.order.mapper;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class OrderReceiptAndReviewMapperContractTest {
    @Test
    void deletingAnOrderRecordOnlyMarksOwnedCompletedOrClosedRows() throws Exception {
        try (var stream = getClass().getClassLoader().getResourceAsStream("mapper/OrderMapper.xml")) {
            assertNotNull(stream);
            String xml = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            int start = xml.indexOf("<update id=\"deleteOrder\">");
            assertTrue(start >= 0);
            String update = xml.substring(start, xml.indexOf("</update>", start));
            assertTrue(update.contains("SET delete_status = 2, version = version + 1"));
            assertTrue(update.contains("WHERE order_id = #{orderId} AND user_id = #{userId}"));
            assertTrue(update.contains("status IN (5, 6) AND delete_status IN (0, 1)"));
        }
    }

    @Test
    void receiptIsOwnerScopedVersionedAndOnlyAdvancesShippedPaidOrders() throws Exception {
        String xml;
        try (var stream = getClass().getClassLoader().getResourceAsStream("mapper/OrderMapper.xml")) {
            assertNotNull(stream);
            xml = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        String receipt = xml.substring(xml.indexOf("<update id=\"receiptOrder\">"), xml.indexOf("</update>", xml.indexOf("<update id=\"receiptOrder\">")));
        assertTrue(receipt.contains("set `status` = 5"));
        assertTrue(receipt.contains("finally_time = UTC_TIMESTAMP(3)"));
        assertTrue(receipt.contains("version = version + 1"));
        assertTrue(receipt.contains("order_id = #{orderId} and user_id=#{userId}"));
        assertTrue(receipt.contains("is_payed=1"));
        assertTrue(receipt.contains("`status` = 3 and version=#{version}"));
    }

    @Test
    void internalReviewFactsRequireTheSameConsumerAndACompletedPaidOrder() throws Exception {
        String xml;
        try (var stream = getClass().getClassLoader().getResourceAsStream("mapper/OrderMapper.xml")) {
            assertNotNull(stream);
            xml = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        int begin = xml.indexOf("<select id=\"getReviewQualification\"");
        assertTrue(begin >= 0, "review qualification statement must exist");
        String query = xml.substring(begin, xml.indexOf("</select>", begin));
        assertTrue(query.contains("oi.order_item_id=#{orderItemId}"));
        assertTrue(query.contains("o.user_id=#{userId}"));
        assertTrue(query.contains("o.status=5 AND o.is_payed=1 AND o.finally_time IS NOT NULL"));
        assertTrue(query.contains("oi.spu_id AS spuId"));
        assertTrue(query.contains("o.finally_time AS completedAt"));
    }
}
