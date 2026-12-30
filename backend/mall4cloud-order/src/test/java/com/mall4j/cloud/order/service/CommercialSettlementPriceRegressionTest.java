package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.multishop.dto.ActivityReservationRequest;
import com.mall4j.cloud.api.multishop.feign.ActivityTransactionFeignClient;
import com.mall4j.cloud.api.product.vo.CommercialPrice;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CommercialSettlementPriceRegressionTest {
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private ActivityTransactionFeignClient activities;
    private CommercialSettlementService service;
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void setUp() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
        jdbc = new JdbcTemplate(source);
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        jdbc.execute("CREATE TABLE order_item(order_item_id BIGINT PRIMARY KEY,order_id BIGINT NOT NULL,user_id BIGINT NOT NULL,sku_id BIGINT NOT NULL,`count` INT NOT NULL)");
        jdbc.execute("CREATE TABLE order_item_commercial_price(order_item_id BIGINT PRIMARY KEY,order_id BIGINT NOT NULL,user_id BIGINT NOT NULL,quote_id VARCHAR(80) NOT NULL,price_json JSON NOT NULL)");
        jdbc.execute("CREATE TABLE order_item_commercial_price_history(quote_id VARCHAR(80) NOT NULL,order_item_id BIGINT NOT NULL,price_json JSON NOT NULL,PRIMARY KEY(quote_id,order_item_id))");
        activities = mock(ActivityTransactionFeignClient.class);
        when(activities.reserve(any())).thenReturn(ServerResponseEntity.success(Map.of("status", "RESERVED")));
        service = new CommercialSettlementService(jdbc, activities, json);
    }

    @Test
    void firstOrderPersistsEveryItemPriceAndReservesTheMatchingLines() {
        item(701, 101, 7, 1001, 2);
        item(702, 101, 7, 1002, 1);
        var quote = snapshot("q-first", "10", List.of(
                pricedItem("1001", 2, 500, 18), pricedItem("1002", 1, 275, null)));

        tx.executeWithoutResult(status -> service.reserve(7, "pg-first", null, quote, List.of(101L)));

        assertEquals(2, count("SELECT COUNT(*) FROM order_item_commercial_price"));
        assertEquals(2, count("SELECT COUNT(*) FROM order_item_commercial_price_history WHERE quote_id='q-first'"));
        assertEquals("q-first", jdbc.queryForObject("SELECT quote_id FROM order_item_commercial_price WHERE order_item_id=701", String.class));
        var request = captor(ActivityReservationRequest.class);
        verify(activities).reserve(request.capture());
        assertEquals(7L, request.getValue().userId());
        assertEquals("pg-first", request.getValue().paymentGroupId());
        assertNull(request.getValue().sourcePaymentGroupId());
        assertEquals(List.of(701L, 702L), request.getValue().lines().stream().map(ActivityReservationRequest.Line::orderItemId).toList());
        assertEquals(List.of(1001L, 1002L), request.getValue().lines().stream().map(ActivityReservationRequest.Line::skuId).toList());
        assertEquals(List.of(2, 1), request.getValue().lines().stream().map(ActivityReservationRequest.Line::quantity).toList());
        assertEquals(18L, request.getValue().lines().get(0).activityId());
        verify(activities, never()).consume(any());
    }

    @Test
    void replacementArchivesThePriorQuoteAndExactRetryDoesNotDuplicateHistory() throws Exception {
        item(701, 101, 7, 1001, 1);
        var original = snapshot("q-original", "10", List.of(pricedItem("1001", 1, 500, 18)));
        var replacement = snapshot("q-replacement", "10", List.of(pricedItem("1001", 1, 450, 19)));

        tx.executeWithoutResult(status -> service.reserve(7, "pg-original", null, original, List.of(101L)));
        tx.executeWithoutResult(status -> service.reserve(7, "pg-original", null, original, List.of(101L)));
        tx.executeWithoutResult(status -> service.reserve(7, "pg-replacement", "pg-original", replacement, List.of(101L)));

        assertEquals(2, count("SELECT COUNT(*) FROM order_item_commercial_price_history WHERE order_item_id=701"));
        assertEquals(1, count("SELECT COUNT(*) FROM order_item_commercial_price_history WHERE quote_id='q-original' AND order_item_id=701"));
        assertEquals(1, count("SELECT COUNT(*) FROM order_item_commercial_price_history WHERE quote_id='q-replacement' AND order_item_id=701"));
        assertEquals("q-replacement", jdbc.queryForObject("SELECT quote_id FROM order_item_commercial_price WHERE order_item_id=701", String.class));
        JsonNode originalJson = readPrice(jdbc.queryForObject("SELECT price_json FROM order_item_commercial_price_history WHERE quote_id='q-original' AND order_item_id=701", String.class));
        JsonNode updatedJson = readPrice(jdbc.queryForObject("SELECT price_json FROM order_item_commercial_price_history WHERE quote_id='q-replacement' AND order_item_id=701", String.class));
        JsonNode current = readPrice(jdbc.queryForObject("SELECT price_json FROM order_item_commercial_price WHERE order_item_id=701", String.class));
        assertEquals(500, originalJson.path("effectivePriceFee").asLong());
        assertEquals(450, updatedJson.path("effectivePriceFee").asLong());
        assertEquals(450, current.path("effectivePriceFee").asLong());
        var requests = org.mockito.ArgumentCaptor.forClass(ActivityReservationRequest.class);
        verify(activities, times(3)).reserve(requests.capture());
        assertEquals("pg-original", requests.getAllValues().get(2).sourcePaymentGroupId());
        assertEquals("pg-replacement", requests.getAllValues().get(2).paymentGroupId());
    }

    @Test
    void replacementWithoutPriorSnapshotCreatesOnlyTheNewPrice() throws Exception {
        item(701, 101, 7, 1001, 1);
        var replacement = snapshot("q-new", "10", List.of(pricedItem("1001", 1, 450, null)));
        tx.executeWithoutResult(status -> service.reserve(7, "pg-new", "pg-legacy", replacement, List.of(101L)));

        assertEquals(1, count("SELECT COUNT(*) FROM order_item_commercial_price_history"));
        assertEquals(1, count("SELECT COUNT(*) FROM order_item_commercial_price_history WHERE quote_id='q-new' AND order_item_id=701"));
        var current = jdbc.queryForObject("SELECT price_json FROM order_item_commercial_price " +
                "WHERE order_item_id=701 AND order_id=101 AND user_id=7 AND quote_id='q-new'", String.class);
        assertEquals(450, readPrice(current).path("effectivePriceFee").asLong());
        var request = captor(ActivityReservationRequest.class);
        verify(activities).reserve(request.capture());
        assertEquals("pg-legacy", request.getValue().sourcePaymentGroupId());
    }

    @Test
    void duplicateItemKeyWithWrongSnapshotOwnerOrOrderCannotOverwriteHistory() {
        item(701, 101, 7, 1001, 1);
        var replacement = snapshot("q-new", "10", List.of(pricedItem("1001", 1, 450, null)));
        for (long[] owner : List.of(new long[]{101, 8}, new long[]{102, 7})) {
            jdbc.update("INSERT INTO order_item_commercial_price VALUES(701,?,?,'q-other',CAST(? AS JSON))",
                    owner[0], owner[1], "{}");
            assertRejected("SERVICE_UNAVAILABLE", () -> tx.executeWithoutResult(status ->
                    service.reserve(7, "pg-new", "pg-old", replacement, List.of(101L))));
            assertEquals("q-other", jdbc.queryForObject(
                    "SELECT quote_id FROM order_item_commercial_price WHERE order_item_id=701 AND order_id=? AND user_id=?",
                    String.class, owner[0], owner[1]));
            assertEquals(0, count("SELECT COUNT(*) FROM order_item_commercial_price_history"));
            jdbc.update("DELETE FROM order_item_commercial_price WHERE order_item_id=701");
        }
        verifyNoInteractions(activities);
    }

    @Test
    void ownerSkuQuantityAndCommercialPriceMismatchesAreRejectedBeforeReservation() {
        item(701, 101, 7, 1001, 1);
        assertRejected("SERVICE_UNAVAILABLE", () -> tx.executeWithoutResult(status -> service.reserve(8, "pg-owner", null,
                snapshot("q-owner", "10", List.of(pricedItem("1001", 1, 500, null))), List.of(101L))));
        assertRejected("SERVICE_UNAVAILABLE", () -> tx.executeWithoutResult(status -> service.reserve(7, "pg-sku", null,
                snapshot("q-sku", "10", List.of(pricedItem("1002", 1, 500, null))), List.of(101L))));
        assertRejected("SERVICE_UNAVAILABLE", () -> tx.executeWithoutResult(status -> service.reserve(7, "pg-count", null,
                snapshot("q-count", "10", List.of(pricedItem("1001", 2, 500, null))), List.of(101L))));
        var wrongPrice = pricedItem("1001", 1, 500, null);
        var snapshotWrongPrice = snapshot("q-price", "10", List.of(new CheckoutQuoteSnapshot.Item(null, "501", "1001", "course", "default", null,
                1, 500, 500, 5, "ACTIVITY", wrongPrice.shopCouponEligibleFee(), wrongPrice.platformCouponEligibleFee(), null, null,
                0, 0, new CommercialPrice("1001", "10", 500, null, null, null, "18", 1, 450L, 450, "ACTIVITY"))));
        assertRejected("SERVICE_UNAVAILABLE", () -> tx.executeWithoutResult(status -> service.reserve(7, "pg-price", null, snapshotWrongPrice, List.of(101L))));
        verifyNoInteractions(activities);
        assertEquals(0, count("SELECT COUNT(*) FROM order_item_commercial_price"));
    }

    @Test
    void downstreamReservationRejectionRollsBackLocalSnapshotAndNeverConsumes() {
        item(701, 101, 7, 1001, 1);
        when(activities.reserve(any())).thenReturn(ServerResponseEntity.fail("PRICE_CHANGED", "synthetic rejection"));

        assertRejected("PRICE_CHANGED", () -> tx.executeWithoutResult(status -> service.reserve(7, "pg-failed", null,
                snapshot("q-failed", "10", List.of(pricedItem("1001", 1, 500, 18))), List.of(101L))));

        assertEquals(0, count("SELECT COUNT(*) FROM order_item_commercial_price"));
        assertEquals(0, count("SELECT COUNT(*) FROM order_item_commercial_price_history"));
        verify(activities, never()).consume(any());
    }

    @Test
    void replacementReservationConflictCannotOverwriteThePreviouslyCommittedPrice() throws Exception {
        item(701, 101, 7, 1001, 1);
        var original = snapshot("q-same", "10", List.of(pricedItem("1001", 1, 500, 18)));
        tx.executeWithoutResult(status -> service.reserve(7, "pg-same", null, original, List.of(101L)));
        when(activities.reserve(any())).thenReturn(ServerResponseEntity.fail("IDEMPOTENCY_CONFLICT", "synthetic conflict"));
        var changed = snapshot("q-same", "10", List.of(pricedItem("1001", 1, 450, 19)));

        assertRejected("IDEMPOTENCY_CONFLICT", () -> tx.executeWithoutResult(status -> service.reserve(7, "pg-same", null, changed, List.of(101L))));

        JsonNode current = readPrice(jdbc.queryForObject("SELECT price_json FROM order_item_commercial_price WHERE order_item_id=701", String.class));
        assertEquals(500, current.path("effectivePriceFee").asLong());
        assertEquals(1, count("SELECT COUNT(*) FROM order_item_commercial_price_history"));
    }

    private void item(long id, long order, long user, long sku, int quantity) {
        jdbc.update("INSERT INTO order_item(order_item_id,order_id,user_id,sku_id,`count`) VALUES(?,?,?,?,?)", id, order, user, sku, quantity);
    }

    private int count(String sql) { return jdbc.queryForObject(sql, Integer.class); }

    private JsonNode readPrice(String encoded) throws Exception {
        JsonNode value = json.readTree(encoded);
        return value.isTextual() ? json.readTree(value.textValue()) : value;
    }

    private CheckoutQuoteSnapshot snapshot(String quoteId, String shopId, List<CheckoutQuoteSnapshot.Item> items) {
        long goods = items.stream().mapToLong(CheckoutQuoteSnapshot.Item::itemTotalFee).sum();
        var shop = new CheckoutQuoteSnapshot.Shop(shopId, "synthetic-shop", items, goods, 0, 0, 0, goods);
        return new CheckoutQuoteSnapshot(quoteId, "submit-token-0123456789", "9", List.of(), List.of(shop),
                goods, 0, 0, 0, goods, List.of(), 0, Map.of(), Map.of(), "CART", null, List.of(), null);
    }

    private CheckoutQuoteSnapshot.Item pricedItem(String sku, int quantity, long unitPrice, Integer activityVersion) {
        Long activity = activityVersion == null ? null : 18L;
        Long activityPrice = activityVersion == null ? null : unitPrice;
        String source = activityVersion == null ? "BASE" : "ACTIVITY";
        var price = new CommercialPrice(sku, "10", unitPrice, null, null, null,
                activity == null ? null : activity.toString(), activityVersion, activityPrice, unitPrice, source);
        return new CheckoutQuoteSnapshot.Item(null, "501", sku, "synthetic-item", "default", null,
                quantity, unitPrice, Math.multiplyExact(unitPrice, quantity), 5, source, price);
    }

    private static <T> org.mockito.ArgumentCaptor<T> captor(Class<T> type) {
        return org.mockito.ArgumentCaptor.forClass(type);
    }

    private void assertRejected(String expectedCode, org.junit.jupiter.api.function.Executable action) {
        ApiV1Exception exception = assertThrows(ApiV1Exception.class, action);
        assertEquals(expectedCode, exception.getCode());
    }
}
