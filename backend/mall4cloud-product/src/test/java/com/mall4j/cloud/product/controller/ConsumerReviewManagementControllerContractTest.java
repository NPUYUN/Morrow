package com.mall4j.cloud.product.controller;

import com.mall4j.cloud.product.controller.multishop.ConsumerReviewManagementController;
import com.mall4j.cloud.product.controller.app.ConsumerReviewController;
import com.mall4j.cloud.product.controller.platform.ProductReviewController;
import com.mall4j.cloud.product.dto.ReviewDecisionDTO;
import com.mall4j.cloud.product.dto.consumer.ReviewDeleteRequest;
import com.mall4j.cloud.product.dto.consumer.ReviewReplyRequest;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;

class ConsumerReviewManagementControllerContractTest {
    @Test
    void buyerReviewManagementUsesFrozenRoutesWithoutChangingSpuApproval() throws Exception {
        assertEquals("/m/reviews", ConsumerReviewManagementController.class.getAnnotation(RequestMapping.class).value()[0]);
        assertEquals("/p/reviews", com.mall4j.cloud.product.controller.platform.ConsumerReviewManagementController.class
                .getAnnotation(RequestMapping.class).value()[0]);
        assertEquals("/p/spu", ProductReviewController.class.getAnnotation(RequestMapping.class).value()[0]);

        Method merchantReply = ConsumerReviewManagementController.class.getMethod(
                "reply", String.class, String.class, ReviewReplyRequest.class);
        assertNull(merchantReply.getParameters()[0].getAnnotation(RequestHeader.class));
        RequestHeader merchantKey = merchantReply.getParameters()[1].getAnnotation(RequestHeader.class);
        assertNotNull(merchantKey);
        assertEquals("Idempotency-Key", merchantKey.value());
        assertFalse(merchantKey.required(), "the key remains optional for already-published clients");
        assertNull(merchantReply.getParameters()[2].getAnnotation(RequestHeader.class));

        Method platformAudit = com.mall4j.cloud.product.controller.platform.ConsumerReviewManagementController.class
                .getMethod("review", String.class, String.class, ReviewDecisionDTO.class);
        RequestHeader header = platformAudit.getParameters()[1].getAnnotation(RequestHeader.class);
        assertNotNull(header);
        assertEquals("Idempotency-Key", header.value());
        assertTrue(header.required());
    }

    @Test
    void consumerReviewDeleteUsesVersionedBodyAndOwnerRoute() throws Exception {
        assertEquals("/a/reviews", ConsumerReviewController.class.getAnnotation(RequestMapping.class).value()[0]);
        Method delete = ConsumerReviewController.class.getMethod("delete", String.class, ReviewDeleteRequest.class);
        DeleteMapping mapping = delete.getAnnotation(DeleteMapping.class);
        assertNotNull(mapping);
        assertEquals("/{reviewId}", mapping.value()[0]);
        assertNotNull(delete.getParameters()[1].getAnnotation(RequestBody.class));
    }
}
