package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.biz.dto.FileReferenceRequest;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import com.mall4j.cloud.api.biz.vo.FileReferenceVO;
import com.mall4j.cloud.api.order.bo.OrderItemReviewQualificationBO;
import com.mall4j.cloud.api.order.constant.OrderStatus;
import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ReviewIntegrationAdaptersTest {
    @Test
    void orderPortUsesTokenUserAndRequiresCompletedOwnedOrderLine() {
        OrderFeignClient order = mock(OrderFeignClient.class);
        OrderItemReviewQualificationBO facts = new OrderItemReviewQualificationBO();
        facts.setOrderItemId(1001L); facts.setUserId(51L); facts.setSpuId(2001L); facts.setShopId(3001L);
        facts.setOrderStatus(OrderStatus.SUCCESS.value()); facts.setCompletedAt(Date.from(Instant.parse("2026-11-01T00:00:00Z")));
        when(order.getReviewQualification(1001L, 51L)).thenReturn(ServerResponseEntity.success(facts));
        OrderFeignReviewQualificationAdapter adapter = new OrderFeignReviewQualificationAdapter(order);

        var result = adapter.findCompletedOwnedOrderItem(51L, 1001L);

        assertTrue(result.completed());
        assertEquals(51L, result.userId());
        assertEquals(2001L, result.spuId());
        verify(order).getReviewQualification(1001L, 51L);
    }

    @Test
    void fileBridgeClaimsOnlyConsumerReviewSceneAndReturnsServiceVerifiedReadyState() {
        FileReferenceFeignClient files = mock(FileReferenceFeignClient.class);
        FileReferenceVO file = new FileReferenceVO(); file.setFileId(88L); file.setScene("REVIEW"); file.setStatus("READY");
        file.setUrl("https://files.example.test/public-review/88.png");
        when(files.claim(any(FileReferenceRequest.class))).thenReturn(ServerResponseEntity.success(List.of(file)));
        BizReviewFileReferenceAdapter adapter = new BizReviewFileReferenceAdapter(files);

        var result = adapter.validateAndReference(51L, List.of("88"), "REVIEW", "PRODUCT_REVIEW", "9001-MAIN", "review-main-key-0001");

        ArgumentCaptor<FileReferenceRequest> captured = ArgumentCaptor.forClass(FileReferenceRequest.class);
        verify(files).claim(captured.capture());
        assertEquals(List.of(88L), captured.getValue().getFileIds());
        assertEquals("REVIEW", captured.getValue().getScene());
        assertEquals("PRODUCT_REVIEW", captured.getValue().getReferenceType());
        assertEquals("9001-MAIN", captured.getValue().getReferenceId());
        assertEquals(SysTypeEnum.ORDINARY.value(), captured.getValue().getOwnerSysType());
        assertEquals(51L, captured.getValue().getOwnerUserId());
        assertNull(captured.getValue().getTenantId());
        assertEquals(file.getUrl(), result.get(0).url());
    }

    @Test
    void claimWithoutVerifiedPublicUrlDoesNotInventAnImageLocation() {
        FileReferenceFeignClient files = mock(FileReferenceFeignClient.class);
        FileReferenceVO file = new FileReferenceVO(); file.setFileId(88L); file.setScene("REVIEW"); file.setStatus("READY");
        when(files.claim(any(FileReferenceRequest.class))).thenReturn(ServerResponseEntity.success(List.of(file)));

        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> new BizReviewFileReferenceAdapter(files)
                .validateAndReference(51L, List.of("88"), "REVIEW", "PRODUCT_REVIEW", "9001-MAIN", "review-main-key-0001"));

        assertEquals("SERVICE_UNAVAILABLE", error.getCode());
    }

    @Test
    void missingOrUnownedCompletedOrderLineIsABusinessRefusalRatherThanADependencyOutage() {
        OrderFeignClient order = mock(OrderFeignClient.class);
        when(order.getReviewQualification(1001L, 51L)).thenReturn(ServerResponseEntity.fail(ResponseEnum.ORDER_NOT_EXIST));
        assertNull(new OrderFeignReviewQualificationAdapter(order).findCompletedOwnedOrderItem(51L, 1001L));
    }
}
