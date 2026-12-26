package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.consumer.ReviewDeleteRequest;
import com.mall4j.cloud.product.dto.consumer.ReviewAppendRequest;
import com.mall4j.cloud.product.dto.consumer.ReviewCreateRequest;
import com.mall4j.cloud.product.mapper.ConsumerReviewMapper;
import com.mall4j.cloud.product.model.ConsumerReview;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ConsumerReviewDeleteServiceTest {
    private static final long OWNER = 51L;
    private ConsumerReviewServiceImpl service;
    private ConsumerReview review;
    private AtomicInteger deletes;
    private AtomicInteger histories;

    @BeforeEach
    void setUp() {
        service = new ConsumerReviewServiceImpl();
        review = new ConsumerReview();
        review.setReviewId(9101L);
        review.setOrderItemId(1001L);
        review.setUserId(OWNER);
        review.setStatus("APPROVED");
        review.setVersion(4);
        review.setRewardEligible(true);
        review.setRewardGranted(true);
        deletes = new AtomicInteger();
        histories = new AtomicInteger();

        ConsumerReviewMapper mapper = (ConsumerReviewMapper) Proxy.newProxyInstance(
                ConsumerReviewMapper.class.getClassLoader(), new Class<?>[]{ConsumerReviewMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getByIdForUpdate" -> review;
                    case "softDelete" -> {
                        deletes.incrementAndGet();
                        review.setDeletedAt((LocalDateTime) args[3]);
                        review.setVersion(((Integer) args[2]) + 1);
                        yield 1;
                    }
                    case "insertModerationHistory" -> {
                        histories.incrementAndGet();
                        assertEquals("CONSUMER_DELETE", args[3]);
                        assertTrue((Boolean) args[11], "the already-granted points fact remains in history");
                        yield 1;
                    }
                    default -> defaultValue(method.getReturnType());
                });
        ReflectionTestUtils.setField(service, "mapper", mapper);

        var identity = new com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO();
        identity.setUserId(OWNER);
        identity.setSysType(SysTypeEnum.ORDINARY.value());
        AuthUserContext.set(identity);
    }

    @AfterEach
    void clearIdentity() {
        AuthUserContext.clean();
    }

    @Test
    void deleteIsVersionedAuditedAndSameIntentReplayDoesNotWriteAgain() {
        var first = service.delete("9101", delete(4));
        assertEquals("9101", first.getReviewId());
        assertTrue(first.isDeleted());
        assertEquals(5, first.getVersion());
        assertEquals("APPROVED", review.getStatus(), "status and reward facts remain available to audit");
        assertTrue(review.getRewardGranted());

        var replay = service.delete("9101", delete(4));
        assertTrue(replay.isDeleted());
        assertEquals(5, replay.getVersion());
        assertEquals(1, deletes.get());
        assertEquals(1, histories.get());
    }

    @Test
    void deletedRecordAlsoAcceptsReturnedVersionButRejectsAnUnrelatedOldVersion() {
        review.setDeletedAt(LocalDateTime.parse("2026-12-21T01:02:03"));
        review.setVersion(5);

        assertEquals(5, service.delete("9101", delete(5)).getVersion());
        ApiV1Exception conflict = assertThrows(ApiV1Exception.class, () -> service.delete("9101", delete(3)));
        assertEquals("VERSION_CONFLICT", conflict.getCode());
        assertEquals(0, deletes.get());
        assertEquals(0, histories.get());
    }

    @Test
    void anotherConsumerCannotDeleteOrProbeTheReview() {
        review.setUserId(OWNER + 1);

        ApiV1Exception missing = assertThrows(ApiV1Exception.class, () -> service.delete("9101", delete(4)));

        assertEquals("NOT_FOUND", missing.getCode());
        assertEquals(0, deletes.get());
        assertEquals(0, histories.get());
    }

    @Test
    void deleteRejectsUnknownReviewState() {
        review.setStatus("UNKNOWN");

        ApiV1Exception rejected = assertThrows(ApiV1Exception.class, () -> service.delete("9101", delete(4)));

        assertEquals("REVIEW_NOT_ALLOWED", rejected.getCode());
        assertEquals(0, deletes.get());
        assertEquals(0, histories.get());
    }

    @Test
    void sharedSensitiveValidationAcceptsNormalTextAndRejectsNormalizedMainAppendAndEditText() throws Exception {
        ReflectionTestUtils.invokeMethod(service, "validateContent", "物流及时，商品符合描述", "content");
        ApiV1Exception main = assertThrows(ApiV1Exception.class, () -> service.create(
                "review-sensitive-create-01", create("这家在赌博", 1001L)));
        ApiV1Exception append = assertThrows(ApiV1Exception.class, () -> service.append(
                "9101", "review-sensitive-append-01", append("赌－博推广", 4)));
        ApiV1Exception edit = assertThrows(ApiV1Exception.class, () -> service.edit("9101",
                new com.fasterxml.jackson.databind.ObjectMapper().readTree(
                        "{\"content\":\"赌 博推广\",\"imageFileIds\":[],\"version\":4}")));

        for (ApiV1Exception error : new ApiV1Exception[]{main, append, edit}) {
            assertEquals("VALIDATION_FAILED", error.getCode());
            assertTrue(error.getFieldErrors().get(0).message().contains("敏感词"));
        }
    }

    private ReviewCreateRequest create(String content, long orderItemId) {
        ReviewCreateRequest request = new ReviewCreateRequest();
        request.setOrderItemId(Long.toString(orderItemId));
        request.setRating(5);
        request.setContent(content);
        request.setImageFileIds(java.util.List.of());
        request.setAnonymous(true);
        return request;
    }

    private ReviewAppendRequest append(String content, int version) {
        ReviewAppendRequest request = new ReviewAppendRequest();
        request.setContent(content);
        request.setImageFileIds(java.util.List.of());
        request.setVersion(version);
        return request;
    }

    private ReviewDeleteRequest delete(int version) {
        ReviewDeleteRequest request = new ReviewDeleteRequest();
        request.setVersion(version);
        return request;
    }

    private static Object defaultValue(Class<?> type) {
        if (type == void.class) return null;
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return null;
    }
}
