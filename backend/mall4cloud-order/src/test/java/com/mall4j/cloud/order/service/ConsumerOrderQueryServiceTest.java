package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.order.dto.app.ConsumerOrderQueryCriteria;
import com.mall4j.cloud.order.dto.app.ConsumerOrderQueryRequest;
import com.mall4j.cloud.order.mapper.ConsumerOrderQueryMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderItem;
import com.mall4j.cloud.order.vo.app.ConsumerOrderPageVO;
import com.mall4j.cloud.order.vo.app.ConsumerOrderSummaryVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConsumerOrderQueryServiceTest {
    @Mock private ConsumerOrderQueryMapper mapper;
    @Mock private OrderTransactionProjectionService projection;

    @Test
    void mysqlRowsAndCountUseOneOwnerScopedFilterAndReturnV1PagingFields() {
        ConsumerOrderQueryService service = new ConsumerOrderQueryService(mapper, projection);
        Order first = order(1001L, 2, 1, 1200L, 3);
        first.setCreateTime(Date.from(Instant.parse("2026-11-29T02:00:00Z")));
        first.setPayTime(Date.from(Instant.parse("2026-11-29T02:01:00Z")));
        first.setUpdateTime(Date.from(Instant.parse("2026-11-29T02:02:00Z")));
        Order second = order(1002L, 2, 1, 900L, 1);
        second.setCreateTime(Date.from(Instant.parse("2026-11-29T01:00:00Z")));
        when(mapper.countOwnedOrders(any())).thenReturn(23L);
        when(mapper.selectOwnedOrderPage(any())).thenReturn(List.of(first, second));
        when(mapper.selectOwnedOrderItems(List.of(1001L, 1002L), 42L))
                .thenReturn(List.of(item(5001L, 1001L, 7001L), item(5002L, 1001L, 7002L), item(5003L, 1002L, 7003L)));
        doAnswer(invocation -> {
            ConsumerOrderSummaryVO row = invocation.getArgument(0);
            row.setPaymentGroupId("group-" + row.getOrderId());
            row.setActualTotal(null);
            row.setActualTotalUnavailableReason("订单尚未支付");
            row.setAvailableActions(List.of("CANCEL_UNPAID"));
            return null;
        }).when(projection).enrich(any(ConsumerOrderSummaryVO.class), any(Order.class), eq(42L));

        ConsumerOrderQueryRequest request = new ConsumerOrderQueryRequest();
        request.setPageNum("2");
        request.setPageSize("10");
        request.setStatus("2");
        request.setSpuName("  耳机  ");
        request.setKeyword("legacy-keyword");
        ConsumerOrderPageVO<ConsumerOrderSummaryVO> result = service.search(identity(42L, 0), request);

        assertEquals(23L, result.getTotal());
        assertEquals(3L, result.getPages());
        assertEquals(2, result.getPageNum());
        assertEquals(10, result.getPageSize());
        assertEquals(List.of(1001L, 1002L), result.getList().stream().map(ConsumerOrderSummaryVO::getOrderId).toList());
        assertEquals(2, result.getList().get(0).getStatus());
        assertEquals(1, result.getList().get(0).getIsPayed());
        assertEquals(3, result.getList().get(0).getTotalNum());
        assertEquals(3, result.getList().get(0).getAllCount());
        assertEquals(first.getCreateTime(), result.getList().get(0).getCreateTime());
        assertEquals(first.getPayTime(), result.getList().get(0).getPayTime());
        assertEquals(first.getUpdateTime(), result.getList().get(0).getUpdateTime());
        assertEquals(List.of(5001L, 5002L), result.getList().get(0).getOrderItems().stream()
                .map(item -> item.getOrderItemId()).toList());
        assertNull(result.getList().get(0).getActualTotal());
        assertEquals("订单尚未支付", result.getList().get(0).getActualTotalUnavailableReason());

        ArgumentCaptor<ConsumerOrderQueryCriteria> countCriteria = ArgumentCaptor.forClass(ConsumerOrderQueryCriteria.class);
        ArgumentCaptor<ConsumerOrderQueryCriteria> pageCriteria = ArgumentCaptor.forClass(ConsumerOrderQueryCriteria.class);
        verify(mapper).countOwnedOrders(countCriteria.capture());
        verify(mapper).selectOwnedOrderPage(pageCriteria.capture());
        assertSame(countCriteria.getValue(), pageCriteria.getValue());
        assertEquals(42L, countCriteria.getValue().getUserId());
        assertEquals(2, countCriteria.getValue().getStatus());
        assertNull(countCriteria.getValue().getOrderId());
        assertEquals("耳机", countCriteria.getValue().getSpuName());
        assertEquals(10L, countCriteria.getValue().getOffset());
        assertEquals(10, countCriteria.getValue().getPageSize());
        verify(mapper).selectOwnedOrderItems(List.of(1001L, 1002L), 42L);
        verify(projection, times(2)).enrich(any(ConsumerOrderSummaryVO.class), any(Order.class), eq(42L));
    }

    @Test
    void legacyKeywordAcceptsOrderNumberOrProductNameAndV1NameWinsWhenBothArePresent() {
        ConsumerOrderQueryService service = new ConsumerOrderQueryService(mapper, projection);
        when(mapper.countOwnedOrders(any())).thenReturn(0L);
        when(mapper.selectOwnedOrderPage(any())).thenReturn(List.of());

        ConsumerOrderQueryRequest legacyOrderId = new ConsumerOrderQueryRequest();
        legacyOrderId.setKeyword("12345");
        service.search(identity(42L, 0), legacyOrderId);

        ConsumerOrderQueryRequest legacyName = new ConsumerOrderQueryRequest();
        legacyName.setKeyword("校园耳机");
        service.search(identity(42L, 0), legacyName);

        ConsumerOrderQueryRequest v1Name = new ConsumerOrderQueryRequest();
        v1Name.setSpuName("新字段商品");
        v1Name.setKeyword("old-field-value");
        service.search(identity(42L, 0), v1Name);

        ArgumentCaptor<ConsumerOrderQueryCriteria> criteria = ArgumentCaptor.forClass(ConsumerOrderQueryCriteria.class);
        verify(mapper, times(3)).countOwnedOrders(criteria.capture());
        assertEquals(12345L, criteria.getAllValues().get(0).getOrderId());
        assertNull(criteria.getAllValues().get(0).getSpuName());
        assertEquals("校园耳机", criteria.getAllValues().get(1).getSpuName());
        assertEquals("新字段商品", criteria.getAllValues().get(2).getSpuName());
    }

    @Test
    void emptyListUsesV1DefaultPagingAndZeroPageCount() {
        ConsumerOrderQueryService service = new ConsumerOrderQueryService(mapper, projection);
        when(mapper.countOwnedOrders(any())).thenReturn(0L);
        when(mapper.selectOwnedOrderPage(any())).thenReturn(List.of());

        ConsumerOrderPageVO<ConsumerOrderSummaryVO> result = service.search(identity(42L, 0), null);

        assertEquals(List.of(), result.getList());
        assertEquals(0L, result.getTotal());
        assertEquals(0L, result.getPages());
        assertEquals(1, result.getPageNum());
        assertEquals(20, result.getPageSize());
        verify(mapper, never()).selectOwnedOrderItems(anyList(), anyLong());
        verifyNoInteractions(projection);
    }

    @Test
    void consumerRoleIsRequiredAndQueryOwnershipCannotComeFromClientFields() {
        ConsumerOrderQueryService service = new ConsumerOrderQueryService(mapper, projection);
        for (int sysType : List.of(SysTypeEnum.MULTISHOP.value(), SysTypeEnum.PLATFORM.value())) {
            ApiV1Exception error = assertThrows(ApiV1Exception.class,
                    () -> service.search(identity(42L, sysType), new ConsumerOrderQueryRequest()));
            assertEquals("FORBIDDEN", error.getCode());
        }
        ApiV1Exception noIdentity = assertThrows(ApiV1Exception.class,
                () -> service.search(null, new ConsumerOrderQueryRequest()));
        assertEquals("A00004", noIdentity.getCode());
        verifyNoInteractions(mapper, projection);
    }

    @Test
    void invalidFiltersAreRejectedWithFieldErrorsBeforeDatabaseAccess() {
        ConsumerOrderQueryService service = new ConsumerOrderQueryService(mapper, projection);
        ConsumerOrderQueryRequest request = new ConsumerOrderQueryRequest();
        request.setPageNum("501");
        assertFieldError(service, request, "pageNum");

        request = new ConsumerOrderQueryRequest();
        request.setPageSize("101");
        assertFieldError(service, request, "pageSize");

        request = new ConsumerOrderQueryRequest();
        request.setStatus("4");
        assertFieldError(service, request, "status");

        request = new ConsumerOrderQueryRequest();
        request.setPageNum("1.5");
        assertFieldError(service, request, "pageNum");

        request = new ConsumerOrderQueryRequest();
        request.setStatus("");
        assertFieldError(service, request, "status");

        request = new ConsumerOrderQueryRequest();
        request.setSpuName("耳".repeat(101));
        assertFieldError(service, request, "spuName");
        verifyNoInteractions(mapper, projection);
    }

    @Test
    void detailRequiresAPositiveLeafIdAndReturnsNotFoundForForeignOrDeletedRows() {
        ConsumerOrderQueryService service = new ConsumerOrderQueryService(mapper, projection);
        ApiV1Exception malformed = assertThrows(ApiV1Exception.class,
                () -> service.getOwnedOrder(identity(42L, 0), "9223372036854775808"));
        assertEquals("VALIDATION_FAILED", malformed.getCode());
        assertEquals("orderId", malformed.getFieldErrors().get(0).field());

        when(mapper.selectOwnedOrder(1001L, 42L)).thenReturn(null);
        ApiV1Exception missing = assertThrows(ApiV1Exception.class,
                () -> service.getOwnedOrder(identity(42L, 0), "1001"));
        assertEquals("NOT_FOUND", missing.getCode());
        verify(mapper).selectOwnedOrder(1001L, 42L);
    }

    private void assertFieldError(ConsumerOrderQueryService service, ConsumerOrderQueryRequest request, String field) {
        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> service.search(identity(42L, 0), request));
        assertEquals("VALIDATION_FAILED", error.getCode());
        assertEquals(field, error.getFieldErrors().get(0).field());
    }

    private UserInfoInTokenBO identity(long userId, int sysType) {
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setUserId(userId);
        identity.setSysType(sysType);
        return identity;
    }

    private Order order(long id, int status, int isPayed, long total, int count) {
        Order order = new Order();
        order.setOrderId(id);
        order.setUserId(42L);
        order.setShopId(301L);
        order.setShopName("示例店铺");
        order.setStatus(status);
        order.setIsPayed(isPayed);
        order.setTotal(total);
        order.setAllCount(count);
        order.setVersion(4L);
        order.setDeleteStatus(0);
        return order;
    }

    private OrderItem item(long itemId, long orderId, long spuId) {
        OrderItem item = new OrderItem();
        item.setOrderItemId(itemId);
        item.setOrderId(orderId);
        item.setUserId(42L);
        item.setSpuId(spuId);
        item.setSkuId(spuId + 1000L);
        item.setCount(1);
        item.setSpuName("耳机");
        item.setSkuName("黑色");
        item.setPrice(400L);
        item.setSpuTotalAmount(400L);
        return item;
    }
}
