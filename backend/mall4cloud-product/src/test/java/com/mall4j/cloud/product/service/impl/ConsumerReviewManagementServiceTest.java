package com.mall4j.cloud.product.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.ReviewDecisionDTO;
import com.mall4j.cloud.product.dto.consumer.ReviewReplyRequest;
import com.mall4j.cloud.product.mapper.ConsumerReviewMapper;
import com.mall4j.cloud.product.model.ConsumerReview;
import com.mall4j.cloud.product.model.ConsumerReviewImage;
import com.mall4j.cloud.product.model.ConsumerReviewOperation;
import com.mall4j.cloud.product.vo.consumer.ReviewMineVO;
import com.mall4j.cloud.product.vo.consumer.ReviewPublicVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ConsumerReviewManagementServiceTest {
    private static final long PLATFORM_USER = 701L;
    private static final long MERCHANT_USER = 801L;
    private static final long SHOP = 501L;
    private ConsumerReviewServiceImpl service;
    private ConsumerReviewMapper mapper;
    private PermissionFeignClient permissions;

    @BeforeEach
    void setUp() {
        service = new ConsumerReviewServiceImpl();
        mapper = mock(ConsumerReviewMapper.class);
        permissions = mock(PermissionFeignClient.class);
        ReflectionTestUtils.setField(service, "mapper", mapper);
        ReflectionTestUtils.setField(service, "permissionFeignClient", permissions);
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(service, "clock", java.time.Clock.fixed(
                java.time.Instant.parse("2026-12-02T03:00:00Z"), java.time.ZoneOffset.UTC));
        when(permissions.checkPermission(anyLong(), anyInt(), anyString(), nullable(Integer.class),
                nullable(Long.class), anyInt())).thenReturn(ServerResponseEntity.success(Boolean.TRUE));
        usePlatform();
    }

    @AfterEach
    void clearIdentity() { AuthUserContext.clean(); }

    @Test
    void requiredNullableAndEmptyReviewFieldsSurviveTheGlobalNonEmptySerializer() {
        ObjectMapper configured = new ObjectMapper().setSerializationInclusion(
                com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY);
        ReviewMineVO mine = new ReviewMineVO(); mine.setImages(List.of()); mine.setAppendImages(List.of());
        var privateJson = configured.valueToTree(mine);
        assertTrue(privateJson.has("rejectionReason")); assertTrue(privateJson.get("rejectionReason").isNull());
        assertTrue(privateJson.has("merchantReply")); assertTrue(privateJson.get("merchantReply").isNull());
        assertEquals(0, privateJson.get("images").size()); assertEquals(0, privateJson.get("appendImages").size());
        ReviewPublicVO published = new ReviewPublicVO(); published.setImages(List.of()); published.setAppendImages(List.of());
        var publicJson = configured.valueToTree(published);
        assertTrue(publicJson.has("avatarUrl")); assertTrue(publicJson.get("avatarUrl").isNull());
        assertTrue(publicJson.has("appendContent")); assertTrue(publicJson.get("appendContent").isNull());
        assertTrue(publicJson.has("merchantReply")); assertTrue(publicJson.get("merchantReply").isNull());
        assertEquals(0, publicJson.get("appendImages").size());
        assertFalse(publicJson.has("orderItemId")); assertFalse(publicJson.has("rejectionReason"));
        var emptyPage = configured.valueToTree(new com.mall4j.cloud.product.vo.ProductReviewPageVO<>(List.of(), 0, 1, 20));
        assertTrue(emptyPage.has("list")); assertEquals(0, emptyPage.get("list").size());
    }

    @Test
    void platformApprovalUsesSingleReviewFactAndLeavesUnimplementedPointsUngrant() {
        ConsumerReview row = review("PENDING", 4);
        ConsumerReviewOperation operation = new ConsumerReviewOperation();
        operation.setStatus("PROCESSING");
        when(mapper.insertModerationOperation(eq(2), eq(PLATFORM_USER), eq("PLATFORM_AUDIT"),
                eq("platform-review-key-0001"), anyString())).thenAnswer(call -> {
            operation.setRequestHash(call.getArgument(4));
            return 1;
        });
        when(mapper.getModerationOperationForUpdate(2, PLATFORM_USER, "PLATFORM_AUDIT", "platform-review-key-0001"))
                .thenReturn(operation);
        when(mapper.getByIdForUpdate(9001L)).thenReturn(row);
        when(mapper.listImages(List.of(9001L), "MAIN")).thenReturn(List.of(image("9401")));
        when(mapper.listImages(List.of(9001L), "APPEND")).thenReturn(List.of());
        when(mapper.audit(9001L, 4, "APPROVED", null, PLATFORM_USER, LocalDateTime.of(2026, 12, 2, 3, 0),
                true, false, "ELIGIBLE_PENDING")).thenAnswer(call -> {
            row.setStatus(call.getArgument(2)); row.setVersion(5); row.setReviewedBy(call.getArgument(4));
            row.setReviewedAt(call.getArgument(5)); row.setRewardEligible(call.getArgument(6));
            row.setRewardGranted(call.getArgument(7)); row.setRewardStatus(call.getArgument(8)); return 1;
        });
        when(mapper.insertModerationHistory(eq(9001L), eq(PLATFORM_USER), eq(2), eq("PLATFORM_APPROVED"),
                eq("PENDING"), eq("APPROVED"), anyString(), isNull(), isNull(), eq(5), eq(true), eq(false), any()))
                .thenReturn(1);
        when(mapper.completeModerationOperation(eq(2), eq(PLATFORM_USER), eq("PLATFORM_AUDIT"),
                eq("platform-review-key-0001"), anyString(), eq("9001"))).thenAnswer(call -> {
            operation.setStatus("COMPLETED"); operation.setResultJson("9001"); return 1;
        });
        when(mapper.getById(9001L)).thenReturn(row);

        ReviewMineVO approved = service.audit("9001", "platform-review-key-0001", decision("APPROVE", 4, ""));

        assertEquals("APPROVED", approved.getStatus());
        assertTrue(approved.getRewardEligible(), "one approved READY image meets the frozen threshold");
        assertFalse(approved.getRewardGranted(), "the points ledger is not integrated");
        assertEquals(List.of("https://files.example/review.jpg"), approved.getImages());
        verify(mapper).audit(9001L, 4, "APPROVED", null, PLATFORM_USER,
                LocalDateTime.of(2026, 12, 2, 3, 0), true, false, "ELIGIBLE_PENDING");
        verify(mapper).insertModerationHistory(9001L, PLATFORM_USER, 2, "PLATFORM_APPROVED", "PENDING",
                "APPROVED", "", null, null, 5, true, false, LocalDateTime.of(2026, 12, 2, 3, 0));
    }

    @Test
    void pendingQueueCanReadItsReadyImagesWhilePublicQueryRemainsApprovalFiltered() {
        ConsumerReview row = review("PENDING", 2);
        when(mapper.listPlatform("PENDING", null, 20, 0L)).thenReturn(List.of(row));
        when(mapper.countPlatform("PENDING", null)).thenReturn(1L);
        when(mapper.listImages(List.of(9001L), "MAIN")).thenReturn(List.of(image("9401")));
        when(mapper.listImages(List.of(9001L), "APPEND")).thenReturn(List.of());

        var page = service.pagePlatform(1, 20, null, null);

        assertEquals("PENDING", page.getList().get(0).getStatus());
        assertEquals(List.of("https://files.example/review.jpg"), page.getList().get(0).getImages());
        verify(mapper).listPlatform("PENDING", null, 20, 0L);
        verify(mapper).countPlatform("PENDING", null);
    }

    @Test
    void sameKeyReplaysAuditAndDoesNotWriteHistoryOrRewardTwice() {
        ConsumerReview row = review("PENDING", 1);
        ConsumerReviewOperation operation = new ConsumerReviewOperation();
        operation.setStatus("PROCESSING");
        AtomicInteger claims = new AtomicInteger();
        when(mapper.insertModerationOperation(eq(2), eq(PLATFORM_USER), eq("PLATFORM_AUDIT"),
                eq("platform-review-key-0002"), anyString())).thenAnswer(call -> {
            if (claims.incrementAndGet() > 1) throw new DuplicateKeyException("existing moderation operation");
            operation.setRequestHash(call.getArgument(4)); return 1;
        });
        when(mapper.getModerationOperationForUpdate(2, PLATFORM_USER, "PLATFORM_AUDIT", "platform-review-key-0002"))
                .thenReturn(operation);
        when(mapper.getByIdForUpdate(9001L)).thenReturn(row);
        when(mapper.listImages(eq(List.of(9001L)), anyString())).thenReturn(List.of());
        when(mapper.audit(eq(9001L), eq(1), eq("APPROVED"), isNull(), eq(PLATFORM_USER), any(),
                anyBoolean(), eq(false), anyString())).thenAnswer(call -> {
            row.setStatus("APPROVED"); row.setVersion(2); row.setRewardEligible(call.getArgument(6));
            row.setRewardGranted(false); row.setRewardStatus(call.getArgument(8)); return 1;
        });
        when(mapper.insertModerationHistory(anyLong(), anyLong(), anyInt(), anyString(), anyString(), anyString(),
                any(), any(), any(), anyInt(), anyBoolean(), anyBoolean(), any())).thenReturn(1);
        when(mapper.completeModerationOperation(anyInt(), anyLong(), anyString(), anyString(), anyString(), anyString()))
                .thenAnswer(call -> { operation.setStatus("COMPLETED"); operation.setResultJson("9001"); return 1; });
        when(mapper.getById(9001L)).thenReturn(row);

        ReviewMineVO first = service.audit("9001", "platform-review-key-0002", decision("APPROVE", 1, ""));
        ReviewMineVO replay = service.audit("9001", "platform-review-key-0002", decision("APPROVE", 1, ""));

        assertEquals(first.getVersion(), replay.getVersion());
        verify(mapper, times(1)).audit(anyLong(), anyInt(), anyString(), any(), anyLong(), any(), anyBoolean(), anyBoolean(), anyString());
        verify(mapper, times(1)).insertModerationHistory(anyLong(), anyLong(), anyInt(), anyString(), anyString(), anyString(),
                any(), any(), any(), anyInt(), anyBoolean(), anyBoolean(), any());
    }

    @Test
    void sameKeyWithDifferentDecisionBodyConflictsBeforeReadingReview() throws Exception {
        ConsumerReviewOperation operation = new ConsumerReviewOperation();
        operation.setStatus("COMPLETED"); operation.setResultJson("9001");
        operation.setRequestHash(sha256("9001|" + new ObjectMapper().writeValueAsString(decision("REJECT", 1, "原因"))));
        when(mapper.getModerationOperationForUpdate(2, PLATFORM_USER, "PLATFORM_AUDIT", "platform-review-key-0003"))
                .thenReturn(operation);

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.audit("9001", "platform-review-key-0003", decision("APPROVE", 1, "")));

        assertEquals("IDEMPOTENCY_CONFLICT", error.getCode());
        verify(mapper, never()).getByIdForUpdate(anyLong());
    }

    @Test
    void staleVersionAndDuplicateAuditCannotChangeTheReviewAgain() {
        ConsumerReviewOperation pendingOperation = new ConsumerReviewOperation();
        pendingOperation.setStatus("PROCESSING");
        when(mapper.insertModerationOperation(anyInt(), anyLong(), anyString(), anyString(), anyString())).thenAnswer(call -> {
            pendingOperation.setRequestHash(call.getArgument(4)); return 1;
        });
        when(mapper.getModerationOperationForUpdate(anyInt(), anyLong(), anyString(), anyString())).thenReturn(pendingOperation);
        ConsumerReview current = review("PENDING", 3);
        when(mapper.getByIdForUpdate(9001L)).thenReturn(current);

        ApiV1Exception stale = assertThrows(ApiV1Exception.class,
                () -> service.audit("9001", "platform-review-key-0004", decision("REJECT", 2, "内容不实")));
        assertEquals("VERSION_CONFLICT", stale.getCode());

        current.setStatus("APPROVED");
        ApiV1Exception repeated = assertThrows(ApiV1Exception.class,
                () -> service.audit("9001", "platform-review-key-0005", decision("APPROVE", 3, "")));
        assertEquals("REVIEW_NOT_ALLOWED", repeated.getCode());
        verify(mapper, never()).audit(anyLong(), anyInt(), anyString(), any(), anyLong(), any(), anyBoolean(), anyBoolean(), anyString());
    }

    @Test
    void merchantReplyIsPersistedForTheSameMineAndPublicProjection() {
        useMerchant(SHOP);
        ConsumerReview row = review("APPROVED", 7);
        row.setMerchantReply("旧回复"); row.setRewardEligible(true); row.setRewardGranted(false);
        when(mapper.getMerchantForUpdate(9001L, SHOP)).thenReturn(row);
        when(mapper.reply(9001L, SHOP, 7, "感谢反馈", MERCHANT_USER, LocalDateTime.of(2026, 12, 2, 3, 0)))
                .thenAnswer(call -> {
                    row.setMerchantReply(call.getArgument(3)); row.setMerchantRepliedBy(call.getArgument(4));
                    row.setMerchantRepliedAt(call.getArgument(5)); row.setVersion(8); return 1;
                });
        when(mapper.insertModerationHistory(9001L, MERCHANT_USER, 1, "MERCHANT_REPLY", "APPROVED", "APPROVED",
                null, "旧回复", "感谢反馈", 8, true, false, LocalDateTime.of(2026, 12, 2, 3, 0))).thenReturn(1);
        when(mapper.getById(9001L)).thenReturn(row);
        when(mapper.listImages(List.of(9001L), "MAIN")).thenReturn(List.of());
        when(mapper.listImages(List.of(9001L), "APPEND")).thenReturn(List.of());

        ReviewMineVO result = service.replyMerchant("9001", reply(7, "感谢反馈"));

        assertEquals("感谢反馈", result.getMerchantReply());
        assertEquals(8, result.getVersion());
        assertFalse(result.getRewardGranted());
        verify(mapper).reply(9001L, SHOP, 7, "感谢反馈", MERCHANT_USER,
                LocalDateTime.of(2026, 12, 2, 3, 0));
        verify(mapper).insertModerationHistory(9001L, MERCHANT_USER, 1, "MERCHANT_REPLY", "APPROVED", "APPROVED",
                null, "旧回复", "感谢反馈", 8, true, false, LocalDateTime.of(2026, 12, 2, 3, 0));
        verify(permissions).checkPermission(MERCHANT_USER, 1, "/m/reviews/9001/reply", null,
                SHOP, 2);
    }

    @Test
    void approvedPublicProjectionSharesPersistedReplyAndReadyImagesWithoutOrderIdentity() throws Exception {
        ConsumerReview row = review("APPROVED", 8);
        row.setMerchantReply("感谢反馈"); row.setAnonymous(true);
        when(mapper.listPublic(2001L, "LATEST", true, 20, 0L)).thenReturn(List.of(row));
        when(mapper.countPublic(2001L, true)).thenReturn(1L);
        when(mapper.listImages(eq(List.of(9001L)), eq("MAIN"))).thenReturn(List.of(image("9401")));
        when(mapper.listImages(eq(List.of(9001L)), eq("APPEND"))).thenReturn(List.of());

        var page = service.pagePublic("2001", 1, 20, "LATEST", true);
        ReviewPublicVO result = page.getList().get(0);

        assertEquals(1L, page.getTotal());
        assertEquals("感谢反馈", result.getMerchantReply());
        assertEquals("匿名用户", result.getNickname());
        assertEquals(List.of("https://files.example/review.jpg"), result.getImages());
        assertThrows(NoSuchFieldException.class, () -> ReviewPublicVO.class.getDeclaredField("orderItemId"));
        assertThrows(NoSuchFieldException.class, () -> ReviewPublicVO.class.getDeclaredField("userId"));
    }

    @Test
    void merchantCannotReadOrReplyAcrossShopsOrWithoutReplyGrant() {
        useMerchant(SHOP);
        ConsumerReview foreign = review("APPROVED", 2); foreign.setShopId(SHOP + 1);
        when(mapper.getMerchantForUpdate(9001L, SHOP)).thenReturn(foreign);
        ApiV1Exception crossShop = assertThrows(ApiV1Exception.class,
                () -> service.replyMerchant("9001", reply(2, "越店回复")));
        assertEquals("NOT_FOUND", crossShop.getCode());
        verify(mapper, never()).reply(anyLong(), anyLong(), anyInt(), anyString(), anyLong(), any());

        ServerResponseEntity<Boolean> denied = new ServerResponseEntity<>();
        denied.setCode("FORBIDDEN"); denied.setMsg("forbidden");
        when(permissions.checkPermission(anyLong(), anyInt(), anyString(), nullable(Integer.class),
                nullable(Long.class), anyInt())).thenReturn(denied);
        ApiV1Exception forbidden = assertThrows(ApiV1Exception.class,
                () -> service.pageMerchant(1, 20, null, null));
        assertEquals("FORBIDDEN", forbidden.getCode());
        verify(mapper, never()).listMerchant(anyLong(), any(), any(), anyInt(), anyLong());
    }

    @Test
    void merchantReplyRejectsStaleVersionPendingAppendAndConcurrentUpdateWithoutHistory() {
        useMerchant(SHOP);
        ConsumerReview row = review("APPROVED", 8);
        when(mapper.getMerchantForUpdate(9001L, SHOP)).thenReturn(row);

        assertEquals("VERSION_CONFLICT", assertThrows(ApiV1Exception.class,
                () -> service.replyMerchant("9001", reply(7, "旧页面回复"))).getCode());

        row.setStatus("PENDING"); row.setAppendContent("新追评等待审核");
        assertEquals("NOT_FOUND", assertThrows(ApiV1Exception.class,
                () -> service.replyMerchant("9001", reply(8, "追评未审回复"))).getCode());

        row.setStatus("APPROVED");
        assertEquals("VERSION_CONFLICT", assertThrows(ApiV1Exception.class,
                () -> service.replyMerchant("9001", reply(8, "并发回复"))).getCode());
        verify(mapper).reply(eq(9001L), eq(SHOP), eq(8), eq("并发回复"), eq(MERCHANT_USER), any());
        verify(mapper, never()).getByIdForUpdate(anyLong());
        verify(mapper, never()).insertModerationHistory(anyLong(), anyLong(), anyInt(), anyString(),
                anyString(), anyString(), any(), any(), any(), anyInt(), anyBoolean(), anyBoolean(), any());
    }

    @Test
    void deniedOrUnavailablePermissionCheckFailsBeforeReviewDataAccess() {
        when(permissions.checkPermission(anyLong(), anyInt(), anyString(), nullable(Integer.class),
                nullable(Long.class), anyInt())).thenReturn(ServerResponseEntity.success(Boolean.FALSE));
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class,
                () -> service.pagePlatform(1, 20, null, "PENDING")).getCode());
        when(permissions.checkPermission(anyLong(), anyInt(), anyString(), nullable(Integer.class),
                nullable(Long.class), anyInt())).thenThrow(new IllegalStateException("permission timeout"));
        assertEquals("SERVICE_UNAVAILABLE", assertThrows(ApiV1Exception.class,
                () -> service.pagePlatform(1, 20, null, "PENDING")).getCode());
        verifyNoInteractions(mapper);
    }

    @Test
    void rejectStoresReasonAndPrivateProjectionKeepsIt() {
        ConsumerReview row = review("PENDING", 2);
        ConsumerReviewOperation operation = new ConsumerReviewOperation();
        operation.setStatus("PROCESSING");
        when(mapper.insertModerationOperation(anyInt(), anyLong(), anyString(), anyString(), anyString())).thenAnswer(call -> {
            operation.setRequestHash(call.getArgument(4)); return 1;
        });
        when(mapper.getModerationOperationForUpdate(anyInt(), anyLong(), anyString(), anyString())).thenReturn(operation);
        when(mapper.getByIdForUpdate(9001L)).thenReturn(row);
        when(mapper.listImages(List.of(9001L), "MAIN")).thenReturn(List.of());
        when(mapper.listImages(List.of(9001L), "APPEND")).thenReturn(List.of());
        when(mapper.audit(eq(9001L), eq(2), eq("REJECTED"), eq("缺少真实体验依据"), eq(PLATFORM_USER), any(),
                eq(false), eq(false), eq("NOT_ELIGIBLE"))).thenAnswer(call -> {
            row.setStatus("REJECTED"); row.setRejectionReason(call.getArgument(3)); row.setVersion(3); return 1;
        });
        when(mapper.insertModerationHistory(anyLong(), anyLong(), anyInt(), anyString(), anyString(), anyString(),
                anyString(), any(), any(), anyInt(), anyBoolean(), anyBoolean(), any())).thenReturn(1);
        when(mapper.completeModerationOperation(anyInt(), anyLong(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(1);
        when(mapper.getById(9001L)).thenReturn(row);

        ReviewMineVO rejected = service.audit("9001", "platform-review-key-0006", decision("REJECT", 2, "缺少真实体验依据"));

        assertEquals("REJECTED", rejected.getStatus());
        assertEquals("缺少真实体验依据", rejected.getRejectionReason());
        assertFalse(rejected.getRewardEligible());
        assertFalse(rejected.getRewardGranted());
    }

    @Test
    void consumerAndMerchantCannotInvokePlatformQueue() {
        useConsumer();
        ApiV1Exception consumer = assertThrows(ApiV1Exception.class,
                () -> service.pagePlatform(1, 20, null, "PENDING"));
        assertEquals("FORBIDDEN", consumer.getCode());

        useMerchant(SHOP);
        ApiV1Exception merchant = assertThrows(ApiV1Exception.class,
                () -> service.pagePlatform(1, 20, null, "PENDING"));
        assertEquals("FORBIDDEN", merchant.getCode());

        usePlatform();
        ServerResponseEntity<Boolean> denied = new ServerResponseEntity<>();
        denied.setCode("FORBIDDEN"); denied.setMsg("review:audit required");
        when(permissions.checkPermission(anyLong(), anyInt(), anyString(), nullable(Integer.class),
                nullable(Long.class), anyInt())).thenReturn(denied);
        ApiV1Exception readOnlyPlatform = assertThrows(ApiV1Exception.class,
                () -> service.pagePlatform(1, 20, null, "PENDING"));
        assertEquals("FORBIDDEN", readOnlyPlatform.getCode());
        verifyNoInteractions(mapper);
    }

    private void usePlatform() {
        UserInfoInTokenBO actor = new UserInfoInTokenBO(); actor.setUserId(PLATFORM_USER);
        actor.setSysType(SysTypeEnum.PLATFORM.value()); AuthUserContext.set(actor);
    }

    private void useMerchant(long shopId) {
        UserInfoInTokenBO actor = new UserInfoInTokenBO(); actor.setUserId(MERCHANT_USER);
        actor.setSysType(SysTypeEnum.MULTISHOP.value()); actor.setTenantId(shopId); AuthUserContext.set(actor);
    }

    private void useConsumer() {
        UserInfoInTokenBO actor = new UserInfoInTokenBO(); actor.setUserId(901L);
        actor.setSysType(SysTypeEnum.ORDINARY.value()); AuthUserContext.set(actor);
    }

    private ConsumerReview review(String status, int version) {
        ConsumerReview row = new ConsumerReview(); row.setReviewId(9001L); row.setOrderItemId(9101L);
        row.setUserId(901L); row.setSpuId(2001L); row.setShopId(SHOP); row.setRating(5);
        row.setContent("实际购买体验良好"); row.setAnonymous(false); row.setNickname("buyer");
        row.setStatus(status); row.setVersion(version); row.setRewardEligible(false); row.setRewardGranted(false);
        row.setRewardStatus("NOT_ELIGIBLE"); row.setCreatedAt(LocalDateTime.of(2026, 11, 30, 0, 0));
        return row;
    }

    private ConsumerReviewImage image(String fileId) {
        ConsumerReviewImage image = new ConsumerReviewImage(); image.setReviewId(9001L);
        image.setStage("MAIN"); image.setFileId(fileId); image.setImageUrl("https://files.example/review.jpg");
        image.setPosition(0); return image;
    }

    private ReviewDecisionDTO decision(String decision, int version, String reason) {
        ReviewDecisionDTO request = new ReviewDecisionDTO(); request.setDecision(decision);
        request.setVersion(version); request.setReason(reason); return request;
    }

    private ReviewReplyRequest reply(int version, String text) {
        ReviewReplyRequest request = new ReviewReplyRequest(); request.setVersion(version); request.setReply(text); return request;
    }

    private String sha256(String text) throws Exception {
        byte[] bytes = java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StringBuilder value = new StringBuilder(); for (byte b : bytes) value.append(String.format("%02x", b)); return value.toString();
    }
}
