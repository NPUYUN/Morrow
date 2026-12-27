package com.mall4j.cloud.product.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.product.vo.OrderItemReviewEligibilityVO;
import com.mall4j.cloud.api.user.feign.UserFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.consumer.ReviewAppendRequest;
import com.mall4j.cloud.product.dto.consumer.ReviewCreateRequest;
import com.mall4j.cloud.product.mapper.ConsumerReviewMapper;
import com.mall4j.cloud.product.model.ConsumerReview;
import com.mall4j.cloud.product.model.ConsumerReviewOperation;
import com.mall4j.cloud.product.service.OrderReviewQualificationPort;
import com.mall4j.cloud.product.service.ReviewFileReferencePort;
import com.mall4j.cloud.product.vo.consumer.ReviewMineVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ConsumerReviewServiceImplTest {
    private static final long USER = 51L;
    private static final Instant NOW = Instant.parse("2026-11-30T00:00:00Z");
    private ConsumerReviewServiceImpl service;
    private ConsumerReviewMapper mapper;
    private SegmentFeignClient segment;
    private ObjectProvider<OrderReviewQualificationPort> orderPort;
    private ObjectProvider<ReviewFileReferencePort> filePort;

    @BeforeEach
    void setUp() {
        service = new ConsumerReviewServiceImpl();
        mapper = mock(ConsumerReviewMapper.class);
        segment = mock(SegmentFeignClient.class);
        orderPort = mock(ObjectProvider.class);
        filePort = mock(ObjectProvider.class);
        ReflectionTestUtils.setField(service, "mapper", mapper);
        ReflectionTestUtils.setField(service, "segmentFeignClient", segment);
        ReflectionTestUtils.setField(service, "userFeignClient", mock(UserFeignClient.class));
        ReflectionTestUtils.setField(service, "orderQualificationProvider", orderPort);
        ReflectionTestUtils.setField(service, "fileReferenceProvider", filePort);
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(service, "clock", Clock.fixed(NOW, ZoneOffset.UTC));
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setUserId(USER);
        identity.setSysType(SysTypeEnum.ORDINARY.value());
        AuthUserContext.set(identity);
    }

    @AfterEach
    void clearIdentity() { AuthUserContext.clean(); }

    @Test
    void reviewTextUsesUnicodeCodePointsAndAllowsExactlyFiveHundred() {
        stubProcessingOperation();
        when(orderPort.getIfAvailable()).thenReturn(null);

        ApiV1Exception acceptedLength = assertThrows(ApiV1Exception.class,
                () -> service.create("review-main-key-0001", create("字".repeat(500), List.of())));
        assertEquals("SERVICE_UNAVAILABLE", acceptedLength.getCode(), "500 code points passes validation and reaches the missing order port");

        ApiV1Exception tooLong = assertThrows(ApiV1Exception.class,
                () -> service.create("review-main-key-0002", create("字".repeat(501), List.of())));
        assertEquals("VALIDATION_FAILED", tooLong.getCode());
        verify(mapper, never()).insertOperation(anyLong(), anyString(), eq("review-main-key-0002"), anyString());
    }

    @Test
    void liveModerationUsesTheSubmissionPolicyWithoutSavingDrafts() {
        ReflectionTestUtils.setField(service, "sensitiveWords", "测试拦截词");
        assertTrue(service.checkContent("这段包含 测·试拦截词"));
        assertFalse(service.checkContent("这段是正常评价"));
        assertEquals("VALIDATION_FAILED", assertThrows(ApiV1Exception.class,
                () -> service.create("review-main-key-0001", create("这段包含 测·试拦截词", List.of()))).getCode());
        verifyNoInteractions(mapper);
    }

    @Test
    void mainReviewIsScopedToConsumerAndStartsPendingAfterOrderQualification() {
        stubProcessingOperation();
        OrderReviewQualificationPort qualification = mock(OrderReviewQualificationPort.class);
        when(orderPort.getIfAvailable()).thenReturn(qualification);
        when(qualification.findCompletedOwnedOrderItem(USER, 1001L))
                .thenReturn(new OrderReviewQualificationPort.Qualification(1001L, USER, 2001L, 3001L, true));
        when(mapper.getByOrderItem(1001L, USER)).thenReturn(null);
        when(segment.getSegmentId("mall4cloud-consumer-review")).thenReturn(ServerResponseEntity.success(9001L));
        when(mapper.insertMain(any())).thenReturn(1);
        when(mapper.completeOperation(eq(USER), eq("MAIN"), anyString(), anyString(), eq("9001"))).thenReturn(1);
        ConsumerReview persistedRow = review(9001L, 1001L, USER, null, 1, utcDate(NOW.plusSeconds(30L * 24 * 3600)));
        persistedRow.setLogisticsRating(4);
        persistedRow.setServiceRating(3);
        when(mapper.getById(9001L)).thenReturn(persistedRow);
        when(mapper.listImages(anyList(), anyString())).thenReturn(List.of());

        ReviewCreateRequest request = create("完成订单体验不错", List.of());
        request.setLogisticsRating(4);
        request.setServiceRating(3);
        ReviewMineVO result = service.create("review-main-key-0003", request);

        assertEquals("PENDING", result.getStatus());
        assertEquals("1001", result.getOrderItemId());
        assertEquals("2001", result.getSpuId());
        assertEquals(4, result.getLogisticsRating());
        assertEquals(3, result.getServiceRating());
        verify(mapper).insertMain(argThat(saved -> Integer.valueOf(4).equals(saved.getLogisticsRating())
                && Integer.valueOf(3).equals(saved.getServiceRating())));
        assertTrue(result.getCanAppend());
        assertEquals("2026-12-30T00:00:00Z", result.getAppendDeadline());
        assertFalse(result.getRewardGranted());
        verify(mapper).insertMain(argThat(row -> row.getUserId().equals(USER)
                && row.getSpuId().equals(2001L) && row.getShopId().equals(3001L)
                && row.getStatus().equals("PENDING")));
    }

    @Test
    void orderQualificationCannotBeBorrowedFromAnotherUserOrIncompleteOrder() {
        stubProcessingOperation();
        OrderReviewQualificationPort qualification = mock(OrderReviewQualificationPort.class);
        when(orderPort.getIfAvailable()).thenReturn(qualification);
        when(qualification.findCompletedOwnedOrderItem(USER, 1001L))
                .thenReturn(new OrderReviewQualificationPort.Qualification(1001L, USER + 1, 2001L, 3001L, true));

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.create("review-main-key-0004", create("测试评价内容", List.of())));

        assertEquals("REVIEW_NOT_ALLOWED", error.getCode());
        verify(mapper, never()).insertMain(any());
        verify(segment, never()).getSegmentId(anyString());
    }

    @Test
    void repeatedMainReviewUsesUniqueOrderItemConstraintAndReturnsKnownConflict() {
        stubProcessingOperation();
        OrderReviewQualificationPort qualification = mock(OrderReviewQualificationPort.class);
        when(orderPort.getIfAvailable()).thenReturn(qualification);
        when(qualification.findCompletedOwnedOrderItem(USER, 1001L))
                .thenReturn(new OrderReviewQualificationPort.Qualification(1001L, USER, 2001L, 3001L, true));
        when(mapper.getByOrderItem(1001L, USER)).thenReturn(review(9001L, 1001L, USER, null, 1, utcDate(NOW.plusSeconds(1))));

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.create("review-main-key-0005", create("重复主评测试", List.of())));

        assertEquals("REVIEW_ALREADY_EXISTS", error.getCode());
        verify(mapper, never()).insertMain(any());
    }

    @Test
    void failedConcurrentUniqueInsertMapsToReviewAlreadyExists() {
        stubProcessingOperation();
        OrderReviewQualificationPort qualification = mock(OrderReviewQualificationPort.class);
        when(orderPort.getIfAvailable()).thenReturn(qualification);
        when(qualification.findCompletedOwnedOrderItem(USER, 1001L))
                .thenReturn(new OrderReviewQualificationPort.Qualification(1001L, USER, 2001L, 3001L, true));
        when(mapper.getByOrderItem(1001L, USER)).thenReturn(null);
        when(segment.getSegmentId("mall4cloud-consumer-review")).thenReturn(ServerResponseEntity.success(9001L));
        when(mapper.insertMain(any())).thenThrow(new DuplicateKeyException("synthetic unique order-item collision"));

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.create("review-main-key-0006", create("重复并发主评", List.of())));

        assertEquals("REVIEW_ALREADY_EXISTS", error.getCode());
        verify(mapper, never()).completeOperation(eq(USER), eq("MAIN"), anyString(), anyString(), anyString());
    }

    @Test
    void appendRejectsExpiredOldVersionDuplicateAndCrossUserObjects() {
        stubProcessingOperation();
        when(mapper.getByIdForUpdate(9101L)).thenReturn(review(9101L, 1001L, USER, null, 1, utcDate(NOW.minusSeconds(1))));
        ApiV1Exception expired = assertThrows(ApiV1Exception.class,
                () -> service.append("9101", "review-append-key-001", append(1)));
        assertEquals("APPEND_REVIEW_EXPIRED", expired.getCode());

        when(mapper.getByIdForUpdate(9102L)).thenReturn(review(9102L, 1002L, USER, null, 2, utcDate(NOW.plusSeconds(60))));
        ApiV1Exception oldVersion = assertThrows(ApiV1Exception.class,
                () -> service.append("9102", "review-append-key-002", append(1)));
        assertEquals("VERSION_CONFLICT", oldVersion.getCode());

        ConsumerReview already = review(9103L, 1003L, USER, "已有追评", 2, utcDate(NOW.plusSeconds(60)));
        when(mapper.getByIdForUpdate(9103L)).thenReturn(already);
        ApiV1Exception duplicate = assertThrows(ApiV1Exception.class,
                () -> service.append("9103", "review-append-key-003", append(2)));
        assertEquals("REVIEW_ALREADY_APPENDED", duplicate.getCode());

        when(mapper.getByIdForUpdate(9104L)).thenReturn(review(9104L, 1004L, USER + 1, null, 1, utcDate(NOW.plusSeconds(60))));
        ApiV1Exception foreign = assertThrows(ApiV1Exception.class,
                () -> service.append("9104", "review-append-key-004", append(1)));
        assertEquals("NOT_FOUND", foreign.getCode());
        verify(mapper, never()).append(anyLong(), anyLong(), anyInt(), anyString(), any(LocalDateTime.class));
    }

    @Test
    void successfulAppendIncrementsVersionAndMakesOldAppendLinkUnavailable() {
        stubProcessingOperation();
        ConsumerReview row = review(9201L, 1101L, USER, null, 1, utcDate(NOW.plusSeconds(3600)));
        row.setStatus("APPROVED");
        when(mapper.getByIdForUpdate(9201L)).thenReturn(row);
        when(mapper.append(eq(9201L), eq(USER), eq(1), eq("追评内容"), any(LocalDateTime.class))).thenAnswer(invocation -> {
            row.setAppendContent(invocation.getArgument(3)); row.setAppendCreatedAt(invocation.getArgument(4));
            row.setStatus("PENDING"); row.setVersion(2); return 1;
        });
        when(mapper.completeOperation(eq(USER), eq("APPEND"), anyString(), anyString(), eq("9201"))).thenReturn(1);
        when(mapper.insertModerationHistory(eq(9201L), eq(USER), eq(SysTypeEnum.ORDINARY.value()),
                eq("APPEND_SUBMITTED"), eq("APPROVED"), eq("PENDING"), isNull(), isNull(), isNull(),
                eq(2), eq(false), eq(false), any(LocalDateTime.class))).thenReturn(1);
        when(mapper.getById(9201L)).thenReturn(row);
        when(mapper.listImages(anyList(), anyString())).thenReturn(List.of());

        ReviewMineVO appended = service.append("9201", "review-append-key-005", append(1));

        assertEquals("追评内容", appended.getAppendContent());
        assertEquals("PENDING", appended.getStatus());
        assertEquals(2, appended.getVersion());
        assertFalse(appended.getCanAppend());
        stubProcessingOperation();
        when(mapper.getByIdForUpdate(9201L)).thenReturn(row);
        ApiV1Exception second = assertThrows(ApiV1Exception.class,
                () -> service.append("9201", "review-append-key-006", append(2)));
        assertEquals("REVIEW_ALREADY_APPENDED", second.getCode());
    }

    @Test
    void sameKeyReplayRestoresCurrentProjectionWithoutRecheckingOrderOrDeadline() {
        ConsumerReviewOperation completed = new ConsumerReviewOperation();
        completed.setRequestHash("irrelevant-until-insert"); completed.setStatus("COMPLETED"); completed.setResultJson("9301");
        when(mapper.insertOperation(eq(USER), eq("MAIN"), eq("review-main-key-0007"), anyString())).thenAnswer(invocation -> {
            completed.setRequestHash(invocation.getArgument(3)); return 1;
        });
        when(mapper.getOperationForUpdate(eq(USER), eq("MAIN"), eq("review-main-key-0007"))).thenReturn(completed);
        when(mapper.getById(9301L)).thenReturn(review(9301L, 1301L, USER, null, 1, utcDate(NOW.minusSeconds(1))));
        when(mapper.listImages(anyList(), anyString())).thenReturn(List.of());

        ReviewMineVO replay = service.create("review-main-key-0007", create("原请求内容", List.of()));

        assertEquals("9301", replay.getReviewId());
        assertFalse(replay.getCanAppend());
        verifyNoInteractions(orderPort, segment);
    }

    @Test
    void sameIdempotencyKeyWithDifferentRequestBodyConflicts() throws Exception {
        ReviewCreateRequest original = create("原始请求", List.of());
        ConsumerReviewOperation old = new ConsumerReviewOperation();
        old.setRequestHash(sha256(new ObjectMapper().writeValueAsString(original)));
        old.setStatus("COMPLETED"); old.setResultJson("9302");
        when(mapper.getOperationForUpdate(USER, "MAIN", "review-main-key-0010")).thenReturn(old);

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.create("review-main-key-0010", create("异体请求", List.of())));

        assertEquals("IDEMPOTENCY_CONFLICT", error.getCode());
        verify(mapper, never()).getById(anyLong());
        verifyNoInteractions(orderPort, segment);
    }

    @Test
    void duplicateOperationInsertCanReplayItsPreviouslyCommittedResult() throws Exception {
        ReviewCreateRequest original = create("原始请求", List.of());
        ConsumerReviewOperation completed = new ConsumerReviewOperation();
        completed.setRequestHash(sha256(new ObjectMapper().writeValueAsString(original)));
        completed.setStatus("COMPLETED"); completed.setResultJson("9302");
        when(mapper.insertOperation(eq(USER), eq("MAIN"), eq("review-main-key-0010"), anyString()))
                .thenThrow(new DuplicateKeyException("duplicate committed operation"));
        when(mapper.getOperationForUpdate(USER, "MAIN", "review-main-key-0010")).thenReturn(completed);
        when(mapper.getById(9302L)).thenReturn(review(9302L, 1301L, USER, null, 1, utcDate(NOW.plusSeconds(60))));
        when(mapper.listImages(anyList(), anyString())).thenReturn(List.of());

        ReviewMineVO restored = service.create("review-main-key-0010", original);

        assertEquals("9302", restored.getReviewId());
        verifyNoInteractions(orderPort, segment);
        verify(mapper, never()).insertMain(any());
    }

    @Test
    void batchFactsKeepSecondOrderLineReviewableAndDoNotCallOrderService() {
        ConsumerReview reviewed = review(9401L, 1401L, USER, null, 1, utcDate(NOW.plusSeconds(3600)));
        when(mapper.getByOrderItems(USER, List.of(1401L, 1402L))).thenReturn(List.of(reviewed));
        when(mapper.findExistingOrderItemIds(List.of(1401L, 1402L))).thenReturn(List.of(1401L));

        List<OrderItemReviewEligibilityVO> rows = service.eligibilityFacts(USER, List.of("1401", "1402"));

        assertFalse(rows.get(0).isReviewable());
        assertEquals("9401", rows.get(0).getReviewId());
        assertTrue(rows.get(1).isReviewable());
        assertNull(rows.get(1).getReviewId());
        verifyNoInteractions(orderPort);
    }

    @Test
    void orderProjectionBridgeReadsOnlyReviewRowsForTheSuppliedUserAndItems() {
        ConsumerReview reviewed = review(9451L, 1451L, USER, "追评", 2, utcDate(NOW.plusSeconds(60)));
        when(mapper.getByOrderItems(USER, List.of(1451L, 1452L))).thenReturn(List.of(reviewed));

        var statuses = service.statusFacts(USER, List.of(1451L, 1452L));

        assertTrue(statuses.get(0).getHasPrimaryReview());
        assertTrue(statuses.get(0).getHasAppendReview());
        assertFalse(statuses.get(1).getHasPrimaryReview());
        verify(mapper).getByOrderItems(USER, List.of(1451L, 1452L));
        verifyNoInteractions(orderPort);
    }

    @Test
    void tenthImageAndInvalidFileOwnerSceneOrStateAreRejected() {
        List<String> ten = java.util.stream.IntStream.rangeClosed(1, 10).mapToObj(String::valueOf).toList();
        ApiV1Exception tooMany = assertThrows(ApiV1Exception.class,
                () -> service.create("review-main-key-0008", create("图片边界测试", ten)));
        assertEquals("VALIDATION_FAILED", tooMany.getCode());

        stubProcessingOperation();
        when(orderPort.getIfAvailable()).thenReturn(null);
        ApiV1Exception nineAllowedByContract = assertThrows(ApiV1Exception.class,
                () -> service.create("review-main-key-0011", create("9张图符合数量上限", List.of("1","2","3","4","5","6","7","8","9"))));
        assertEquals("SERVICE_UNAVAILABLE", nineAllowedByContract.getCode(), "9 images pass input validation and reach the unavailable order bridge");

        for (ReviewFileReferencePort.ReadyFile invalid : List.of(
                new ReviewFileReferencePort.ReadyFile("1", "https://example.test/1.jpg", USER, "AVATAR", "READY"),
                new ReviewFileReferencePort.ReadyFile("1", "https://example.test/1.jpg", USER, "REVIEW", "UPLOADING"),
                new ReviewFileReferencePort.ReadyFile("1", "https://example.test/1.jpg", USER + 1, "REVIEW", "READY"))) {
            stubProcessingOperation();
            OrderReviewQualificationPort qualification = mock(OrderReviewQualificationPort.class);
            when(orderPort.getIfAvailable()).thenReturn(qualification);
            when(qualification.findCompletedOwnedOrderItem(USER, 1001L))
                    .thenReturn(new OrderReviewQualificationPort.Qualification(1001L, USER, 2001L, 3001L, true));
            when(mapper.getByOrderItem(1001L, USER)).thenReturn(null);
            when(segment.getSegmentId("mall4cloud-consumer-review")).thenReturn(ServerResponseEntity.success(9501L));
            when(filePort.getIfAvailable()).thenReturn((idsUser, fileIds, scene, reference, referenceId, key) -> List.of(invalid));

            ApiV1Exception fileError = assertThrows(ApiV1Exception.class,
                    () -> service.create("review-main-key-0009", create("带图评价测试", List.of("1"))));
            assertEquals("FILE_NOT_READY", fileError.getCode());
            verify(mapper, never()).insertMain(any());
            reset(mapper, segment, orderPort, filePort);
            ReflectionTestUtils.setField(service, "mapper", mapper);
            ReflectionTestUtils.setField(service, "segmentFeignClient", segment);
            ReflectionTestUtils.setField(service, "orderQualificationProvider", orderPort);
            ReflectionTestUtils.setField(service, "fileReferenceProvider", filePort);
        }
    }

    @Test
    void approvedSummaryReadsOnlyTheAuthoritativeAggregateProjection() {
        when(mapper.aggregateApproved(2001L)).thenReturn(Map.of("review_count", 3L, "average_rating", 4.7));

        var summary = service.summary(2001L);

        assertEquals(3, summary.getCount());
        assertEquals(4.7d, summary.getAverageRating(), 0.0d);
        verify(mapper).aggregateApproved(2001L);
    }

    private void stubProcessingOperation() {
        AtomicReference<ConsumerReviewOperation> claim = new AtomicReference<>(new ConsumerReviewOperation());
        claim.get().setStatus("PROCESSING");
        when(mapper.insertOperation(anyLong(), anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            claim.get().setRequestHash(invocation.getArgument(3)); return 1;
        });
        when(mapper.getOperationForUpdate(anyLong(), anyString(), anyString())).thenAnswer(invocation -> claim.get());
    }

    private ReviewCreateRequest create(String content, List<String> images) {
        ReviewCreateRequest request = new ReviewCreateRequest();
        request.setOrderItemId("1001"); request.setRating(5); request.setContent(content);
        request.setImageFileIds(images); request.setAnonymous(true); return request;
    }

    private ReviewAppendRequest append(int version) {
        ReviewAppendRequest request = new ReviewAppendRequest();
        request.setContent("追评内容"); request.setImageFileIds(List.of()); request.setVersion(version); return request;
    }

    private ConsumerReview review(Long id, Long itemId, Long owner, String appendContent, Integer version, LocalDateTime deadline) {
        ConsumerReview row = new ConsumerReview();
        row.setReviewId(id); row.setOrderItemId(itemId); row.setUserId(owner); row.setSpuId(2001L); row.setShopId(3001L);
        row.setRating(5); row.setContent("测试评价内容足以支撑服务校验"); row.setAnonymous(true);
        row.setNickname("匿名用户"); row.setStatus("PENDING"); row.setCreatedAt(utcDate(NOW));
        row.setAppendDeadline(deadline); row.setAppendContent(appendContent); row.setVersion(version); return row;
    }

    private LocalDateTime utcDate(Instant value) { return LocalDateTime.ofInstant(value, ZoneOffset.UTC); }

    private String sha256(String value) throws Exception {
        byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) result.append(String.format("%02x", b));
        return result.toString();
    }
}
