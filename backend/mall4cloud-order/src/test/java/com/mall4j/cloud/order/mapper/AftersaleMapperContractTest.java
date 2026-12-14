package com.mall4j.cloud.order.mapper;

import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AftersaleMapperContractTest {
    @Test
    void reservationAndCancellationQueriesStayLineScopedAndSerializeOnRows() throws Exception {
        String mapper = Files.readString(Path.of("src/main/resources/mapper/AftersaleMapper.xml"));
        String checkout = Files.readString(Path.of("src/main/resources/mapper/CheckoutMapper.xml"));
        String consumer = Files.readString(Path.of("src/main/resources/mapper/ConsumerOrderQueryMapper.xml"));

        assertTrue(mapper.contains("aftersale_id=#{aftersaleId} AND user_id=#{userId} FOR UPDATE"));
        assertTrue(mapper.contains("status='PENDING_REVIEW'"));
        assertTrue(mapper.contains("status='RELEASED'"));
        assertTrue(mapper.contains("INSERT INTO order_aftersale_file"));
        assertTrue(mapper.contains("FROM order_aftersale_file WHERE user_id=#{userId}"));
        assertTrue(checkout.contains("status IN ('RESERVED','UNKNOWN')"));
        assertTrue(checkout.contains("status='SUCCEEDED' THEN refund_goods_fee"));
        assertTrue(consumer.contains("selectOwnedOrderForUpdate"));
        assertTrue(consumer.contains("AND o.user_id = #{userId}"));
    }
}
