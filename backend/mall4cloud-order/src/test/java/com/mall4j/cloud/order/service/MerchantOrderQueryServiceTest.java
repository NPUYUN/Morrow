package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.order.dto.merchant.MerchantOrderQueryCriteria;
import com.mall4j.cloud.order.dto.merchant.MerchantOrderQueryRequest;
import com.mall4j.cloud.order.mapper.MerchantOrderQueryMapper;
import com.mall4j.cloud.order.mapper.OrderShippingMapper;
import com.mall4j.cloud.order.model.LogisticsCarrier;
import com.mall4j.cloud.order.controller.app.LogisticsCarrierController;
import com.mall4j.cloud.order.vo.app.ConsumerOrderPageVO;
import com.mall4j.cloud.order.vo.merchant.MerchantOrderSummaryVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MerchantOrderQueryServiceTest {
    @Mock private MerchantOrderQueryMapper mapper;
    @Mock private OrderShippingMapper shippingMapper;
    @Mock private OrderTransactionProjectionService projection;

    @Test
    void publicCarrierDictionaryWorksWithoutIdentityAndExposesOnlyEnabledCarriers() throws Exception {
        MerchantOrderQueryService service = new MerchantOrderQueryService(mapper, shippingMapper, projection);
        LogisticsCarrier enabled = new LogisticsCarrier();
        enabled.setCarrierCode("TEST_CARRIER"); enabled.setName("测试承运商");
        enabled.setTrackingPattern("TEST[0-9]+"); enabled.setEnabled(true);
        LogisticsCarrier disabled = new LogisticsCarrier();
        disabled.setCarrierCode("DISABLED"); disabled.setEnabled(false);
        when(shippingMapper.listEnabledCarriers()).thenReturn(List.of(enabled, disabled));
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders
                .standaloneSetup(new LogisticsCarrierController(service)).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/ua/logistics/carriers"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("00000"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data.length()").value(1))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data[0].carrierCode").value("TEST_CARRIER"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data[0].enabled").value(true));
        verifyNoInteractions(mapper, projection);
    }

    @Test
    void merchantListUsesTokenShopAndOneFilterForCountAndRows() {
        MerchantOrderQueryService service = new MerchantOrderQueryService(mapper, shippingMapper, projection);
        when(mapper.countOrders(any())).thenReturn(23L);
        when(mapper.selectOrderPage(any())).thenReturn(List.of());
        MerchantOrderQueryRequest request = new MerchantOrderQueryRequest();
        request.setPageNum("2"); request.setPageSize("10"); request.setStatus("2");
        request.setKeyword("  耳机 "); request.setOrderId("1001");
        request.setRecipientPhone(" 01012345678 ");
        request.setRecipientPhoneMatch("EXACT");
        request.setStartsAt("2026-12-20T16:00:00Z");
        request.setEndsAt("2026-12-21T15:59:59.999Z");

        ConsumerOrderPageVO<MerchantOrderSummaryVO> result = service.search(identity(80L, 1, 77L), request);

        assertEquals(23L, result.getTotal());
        assertEquals(3L, result.getPages());
        assertEquals(2, result.getPageNum());
        assertEquals(10, result.getPageSize());
        ArgumentCaptor<MerchantOrderQueryCriteria> count = ArgumentCaptor.forClass(MerchantOrderQueryCriteria.class);
        ArgumentCaptor<MerchantOrderQueryCriteria> rows = ArgumentCaptor.forClass(MerchantOrderQueryCriteria.class);
        verify(mapper).countOrders(count.capture());
        verify(mapper).selectOrderPage(rows.capture());
        assertSame(count.getValue(), rows.getValue());
        assertEquals(77L, count.getValue().shopId());
        assertEquals(2, count.getValue().status());
        assertEquals(1001L, count.getValue().orderId());
        assertEquals("耳机", count.getValue().keyword());
        assertEquals("01012345678", count.getValue().recipientPhone());
        assertTrue(count.getValue().exactPhoneMatch());
        assertTrue(count.getValue().startsAt().before(count.getValue().endsAt()));
        assertEquals(10L, count.getValue().offset());
        verifyNoInteractions(shippingMapper, projection);
    }

    @Test
    void consumerAndPlatformCannotReadMerchantOrders() {
        MerchantOrderQueryService service = new MerchantOrderQueryService(mapper, shippingMapper, projection);
        for (int sysType : List.of(0, 2)) {
            ApiV1Exception error = assertThrows(ApiV1Exception.class,
                    () -> service.search(identity(80L, sysType, 77L), null));
            assertEquals("FORBIDDEN", error.getCode());
        }
        assertThrows(ApiV1Exception.class, () -> service.search(null, null));
        verifyNoInteractions(mapper, shippingMapper, projection);
    }

    @Test
    void addressMustBeAttachedToAnOrderInTheTokenShop() {
        MerchantOrderQueryService service = new MerchantOrderQueryService(mapper, shippingMapper, projection);
        when(mapper.selectAddressForShop(91L, 77L)).thenReturn(null);
        when(mapper.addressUsedByOtherShop(91L, 77L)).thenReturn(true);

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.address(identity(80L, 1, 77L), "91"));

        assertEquals("FORBIDDEN", error.getCode());
        verify(mapper).selectAddressForShop(91L, 77L);
        verify(mapper).addressUsedByOtherShop(91L, 77L);
    }

    @Test
    void malformedPageAndAddressIdFailBeforeDatabaseAccess() {
        MerchantOrderQueryService service = new MerchantOrderQueryService(mapper, shippingMapper, projection);
        MerchantOrderQueryRequest request = new MerchantOrderQueryRequest();
        request.setPageNum("501");
        ApiV1Exception pageError = assertThrows(ApiV1Exception.class,
                () -> service.search(identity(80L, 1, 77L), request));
        assertEquals("VALIDATION_FAILED", pageError.getCode());
        assertEquals("pageNum", pageError.getFieldErrors().get(0).field());

        ApiV1Exception idError = assertThrows(ApiV1Exception.class,
                () -> service.address(identity(80L, 1, 77L), "0"));
        assertEquals("orderAddrId", idError.getFieldErrors().get(0).field());
        verifyNoInteractions(mapper, shippingMapper, projection);
    }

    private UserInfoInTokenBO identity(long userId, int sysType, long shopId) {
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setUserId(userId); identity.setSysType(sysType); identity.setTenantId(shopId);
        return identity;
    }
}
