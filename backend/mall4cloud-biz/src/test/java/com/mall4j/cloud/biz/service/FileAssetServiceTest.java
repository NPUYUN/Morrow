package com.mall4j.cloud.biz.service;

import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.biz.dto.FileReferenceRequest;
import com.mall4j.cloud.api.biz.dto.FileReferenceAccessRequest;
import com.mall4j.cloud.api.order.feign.AftersaleFileContextFeignClient;
import com.mall4j.cloud.api.order.dto.AftersaleFileContextRequest;
import com.mall4j.cloud.api.biz.vo.FileReferenceVO;
import com.mall4j.cloud.biz.config.MinioTemplate;
import com.mall4j.cloud.biz.config.OssConfig;
import com.mall4j.cloud.biz.dto.FileCompleteRequest;
import com.mall4j.cloud.biz.dto.FileCreateRequest;
import com.mall4j.cloud.biz.mapper.FileAssetMapper;
import com.mall4j.cloud.biz.model.FileAsset;
import com.mall4j.cloud.biz.vo.FileInfoVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import io.minio.StatObjectResponse;
import java.io.ByteArrayInputStream;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FileAssetServiceTest {
    private final FileAssetMapper mapper = mock(FileAssetMapper.class);
    private final MinioTemplate storage = mock(MinioTemplate.class);
    private final OssConfig oss = mock(OssConfig.class);
    private final ClamAvFileScanner scanner = mock(ClamAvFileScanner.class);
    private final AftersaleFileContextFeignClient aftersaleContext = mock(AftersaleFileContextFeignClient.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final UserInfoInTokenBO consumer = identity(0, null);
    private FileAssetService service;
    private static final String HASH = "a".repeat(64);
    private static final Timestamp EXPIRY = Timestamp.from(Instant.now().plusSeconds(300));

    @BeforeEach
    void setUp() throws Exception {
        when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        when(oss.getBucket()).thenReturn("public");
        when(oss.getPrivateBucket()).thenReturn("private");
        when(oss.getPublicEndpoint()).thenReturn("http://127.0.0.1:9000");
        when(scanner.isConfigured()).thenReturn(true);
        when(scanner.scan(any())).thenReturn(ClamAvFileScanner.Result.CLEAN);
        when(storage.getObject(anyString(), anyString())).thenAnswer(invocation -> new ByteArrayInputStream(new byte[0]));
        service = new FileAssetService(mapper, storage, oss, scanner, manager, aftersaleContext);
    }

    @Test
    void lateScannerCannotOverwriteOrDeleteTheWinningReadyObject() throws Exception {
        FileAsset processing = asset("PROCESSING", null, EXPIRY);
        FileAsset ready = asset("READY", "winner-object", EXPIRY);
        when(mapper.find(1L, false)).thenReturn(processing, processing, ready);
        when(mapper.find(1L, true)).thenReturn(ready);
        assertEquals("http://127.0.0.1:9000/public/winner-object", service.get(consumer, 1).getUrl());
        verify(storage, never()).copyObject(anyString(), anyString(), anyString(), anyString());
        verify(storage, never()).removeObject("public", "winner-object");
        verify(mapper, never()).markReady(anyLong(), anyString(), anyString());
    }

    @Test
    void deletionWinningBeforePublishCannotBeResurrected() throws Exception {
        FileAsset processing = asset("PROCESSING", null, EXPIRY);
        when(mapper.find(1L, false)).thenReturn(processing, processing, null);
        when(mapper.find(1L, true)).thenReturn(null);
        assertThrows(ApiV1Exception.class, () -> service.get(consumer, 1));
        verify(storage, never()).copyObject(anyString(), anyString(), anyString(), anyString());
        verify(mapper, never()).markReady(anyLong(), anyString(), anyString());
    }

    @Test
    void publisherRechecksLockedStateBeforeCopyingAndUsesAnOwnedCandidate() throws Exception {
        AtomicReference<FileAsset> state = new AtomicReference<>(asset("PROCESSING", null, EXPIRY));
        when(mapper.find(1L, false)).thenAnswer(invocation -> state.get());
        when(mapper.find(1L, true)).thenAnswer(invocation -> state.get());
        when(mapper.markReady(eq(1L), eq("public"), anyString())).thenAnswer(invocation -> {
            state.set(asset("READY", invocation.getArgument(2), EXPIRY));
            return 1;
        });
        assertEquals("READY", service.get(consumer, 1).getStatus());
        ArgumentCaptor<String> candidate = ArgumentCaptor.forClass(String.class);
        // Observe only the publication operations: preliminary/final read counts are implementation details.
        var order = inOrder(mapper, storage);
        order.verify(mapper).find(1L, true);
        order.verify(storage).copyObject(eq("private"), eq("snapshot"), eq("public"), candidate.capture());
        order.verify(mapper).markReady(1L, "public", candidate.getValue());
        assertTrue(candidate.getValue().startsWith("morrow/ready/0/7/1/"));
        verify(storage, never()).removeObject(eq("public"), anyString());
    }

    @Test
    void unavailableScannerNeverPublishesReady() throws Exception {
        FileAsset processing = asset("PROCESSING", null, EXPIRY);
        when(mapper.find(1L, false)).thenReturn(processing);
        when(scanner.scan(any())).thenReturn(ClamAvFileScanner.Result.UNAVAILABLE);
        assertEquals("PROCESSING", service.get(consumer, 1).getStatus());
        verify(storage, never()).copyObject(anyString(), anyString(), anyString(), anyString());
        verify(mapper, never()).markReady(anyLong(), anyString(), anyString());
    }

    @Test
    void infectedScanRejectsTheFileAndNeverPublishesTheSnapshot() throws Exception {
        AtomicReference<FileAsset> state = new AtomicReference<>(asset("PROCESSING", null, EXPIRY));
        when(mapper.find(1L, false)).thenAnswer(invocation -> state.get());
        when(mapper.find(1L, true)).thenAnswer(invocation -> state.get());
        when(scanner.scan(any())).thenReturn(ClamAvFileScanner.Result.INFECTED);
        doAnswer(invocation -> {
            FileAsset current = state.get();
            state.set(new FileAsset(current.fileId(), current.ownerSysType(), current.ownerUserId(), current.tenantId(),
                    current.scene(), current.fileName(), current.declaredContentType(), current.contentType(),
                    current.declaredSize(), current.size(), current.declaredSha256(), current.sha256(),
                    current.privateFile(), "REJECTED", current.bucketName(), current.stagingBucket(),
                    current.stagingObjectKey(), current.snapshotObjectKey(), null, current.expiresAt(),
                    current.completeKey(), current.completeSha256(), "INFECTED", null, current.deletedAt(), current.contextId()));
            return null;
        }).when(mapper).markRejected(eq(1L), anyString(), anyString(), eq("INFECTED"), isNull());

        FileInfoVO result = service.get(consumer, 1L);

        assertEquals("REJECTED", result.getStatus());
        assertNull(result.getUrl());
        verify(mapper).markRejected(1L, "complete_key_123456", HASH, "INFECTED", null);
        verify(storage, never()).copyObject(anyString(), anyString(), anyString(), anyString());
        verify(mapper, never()).markReady(anyLong(), anyString(), anyString());
        verify(storage).removeObject("private", "snapshot");
    }

    @Test
    void activeReferenceBlocksDeletionBeforeAnyObjectIsRemoved() throws Exception {
        when(mapper.findIncludingDeleted(1L, true)).thenReturn(asset("READY", "public-object", EXPIRY));
        when(mapper.activeReferences(1L)).thenReturn(1);

        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> service.delete(consumer, 1L));

        assertEquals("RESOURCE_IN_USE", error.getCode());
        verify(mapper, never()).softDelete(anyLong());
        verify(storage, never()).removeObject(anyString(), anyString());
    }

    @Test
    void privateReadUrlRequiresAnActiveReferenceAndIsShortLived() {
        when(mapper.find(1L, false)).thenReturn(privateReadyAsset());
        when(mapper.hasReference(1L, "AFTERSALE_EVIDENCE", "case-1")).thenReturn(true);
        when(storage.getPresignedGetUrl("private", "private-object", 300))
                .thenReturn("http://127.0.0.1:9000/private/signed-read");

        assertEquals("http://127.0.0.1:9000/private/signed-read",
                service.privateReferenceUrl(1L, "AFTERSALE_EVIDENCE", "case-1"));

        when(mapper.hasReference(1L, "AFTERSALE_EVIDENCE", "case-2")).thenReturn(false);
        assertThrows(ApiV1Exception.class,
                () -> service.privateReferenceUrl(1L, "AFTERSALE_EVIDENCE", "case-2"));
        verify(storage, times(1)).getPresignedGetUrl("private", "private-object", 300);
    }

    @Test
    void staleExpiredReadCannotRejectAConcurrentlyCompletedUpload() {
        FileAsset uploading = asset("UPLOADING", null, Timestamp.from(Instant.now().minusSeconds(1)));
        FileAsset processing = asset("PROCESSING", null, EXPIRY);
        when(mapper.find(1L, false)).thenReturn(uploading, processing, processing, processing);
        when(scanner.isConfigured()).thenReturn(false);
        assertEquals("PROCESSING", service.get(consumer, 1).getStatus());
        verify(mapper).expireUploading(1L);
        verify(mapper, never()).markRejected(anyLong(), any(), any(), any(), any());
    }

    @Test
    void anotherIdentityWithTheSameNumericUserIdCannotReadTheFile() {
        when(mapper.find(1L, false)).thenReturn(asset("READY", "winner-object", EXPIRY));
        assertThrows(ApiV1Exception.class, () -> service.get(identity(1, 99L), 1));
        verifyNoInteractions(storage);
    }

    @Test
    void consumerCanUploadQualificationsBeforeObtainingMerchantIdentity() {
        FileCreateRequest request = new FileCreateRequest();
        request.setScene("SHOP_QUALIFICATION"); request.setFileName("qualification.pdf");
        request.setContentType("application/pdf"); request.setSize(100L); request.setSha256(HASH);
        when(mapper.insert(eq(0), eq(7L), isNull(), eq("SHOP_QUALIFICATION"), isNull(), anyString(),
                eq("application/pdf"), eq(100L), eq(HASH), eq(true), eq("private"), anyString(), any())).thenReturn(1L);
        when(storage.getPresignedPutUrl(eq("private"), anyString(), eq(300), eq("application/pdf")))
                .thenReturn("http://127.0.0.1:9000/private/staging");
        assertEquals(1L, service.createTicket(consumer, request).getFileId());
    }

    @Test
    void consumerAftersaleTicketAcceptsTenMibAndRejectsWebp() {
        FileCreateRequest request = new FileCreateRequest();
        request.setScene("AFTERSALE"); request.setFileName("proof.jpg"); request.setContentType("image/jpeg");
        request.setSize(10L * 1024L * 1024L); request.setSha256(HASH);
        when(mapper.insert(eq(0), eq(7L), isNull(), eq("AFTERSALE"), isNull(), anyString(), eq("image/jpeg"),
                eq(10L * 1024L * 1024L), eq(HASH), eq(true), eq("private"), anyString(), any())).thenReturn(9401L);
        when(storage.getPresignedPutUrl(eq("private"), anyString(), eq(300), eq("image/jpeg")))
                .thenReturn("http://127.0.0.1:9000/private/staging");

        var ticket = service.createTicket(consumer, request);

        assertEquals(10L * 1024L * 1024L, ticket.getMaxSize());
        request.setContentType("image/webp"); request.setSize(100L);
        assertEquals("FILE_TYPE_INVALID", assertThrows(ApiV1Exception.class,
                () -> service.createTicket(consumer, request)).getCode());
        verify(mapper, times(1)).insert(eq(0), eq(7L), isNull(), eq("AFTERSALE"), isNull(), anyString(),
                eq("image/jpeg"), eq(10L * 1024L * 1024L), eq(HASH), eq(true), eq("private"), anyString(), any());
    }

    @Test
    void aftersaleCompletionRejectsWebpBytesEvenWhenDeclaredAsJpeg() throws Exception {
        byte[] webp = new byte[] {'R','I','F','F',0,0,0,0,'W','E','B','P'};
        FileAsset uploading = new FileAsset(1L, 0, 7L, null, "AFTERSALE", "proof.jpg", "image/jpeg", null,
                (long) webp.length, null, HASH, null, true, "UPLOADING", "private", "private", "staging",
                "snapshot", null, EXPIRY, null, null, "PENDING", null, null, null);
        when(mapper.find(1L, false)).thenReturn(uploading);
        when(mapper.find(1L, true)).thenReturn(uploading);
        okhttp3.Headers headers = new okhttp3.Headers.Builder().add("Content-Length", Integer.toString(webp.length))
                .add("Content-Type", "image/jpeg").add("Last-Modified", "Wed, 21 Oct 2015 07:28:00 GMT").build();
        when(storage.statObject("private", "morrow/quarantine/1"))
                .thenReturn(new StatObjectResponse(headers, "private", null, "morrow/quarantine/1"));
        when(storage.getObject("private", "morrow/quarantine/1")).thenReturn(new ByteArrayInputStream(webp));
        FileCompleteRequest complete = new FileCompleteRequest(); complete.setSha256(HASH);

        assertEquals("FILE_TYPE_INVALID", assertThrows(ApiV1Exception.class,
                () -> service.complete(consumer, 1L, complete, "complete_key_123456")).getCode());

        verify(mapper).markRejected(1L, "complete_key_123456", HASH, "CONTENT_MIME_MISMATCH", "FILE_TYPE_INVALID");
        verify(mapper, never()).setSnapshot(anyLong(), anyString(), anyString(), anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    void inspectionUploadRequiresTheAuthenticatedShopAndServerVerifiedAftersaleContext() {
        UserInfoInTokenBO merchant = identity(1, 99L); merchant.setUserId(8L);
        FileCreateRequest request = new FileCreateRequest(); request.setScene("AFTERSALE_INSPECTION");
        request.setContextId("900"); request.setFileName("return-proof.jpg"); request.setContentType("image/jpeg");
        request.setSize(100L); request.setSha256(HASH);
        when(aftersaleContext.authorize(any(AftersaleFileContextRequest.class))).thenReturn(ServerResponseEntity.success(true));
        when(mapper.insert(eq(1), eq(8L), eq(99L), eq("AFTERSALE_INSPECTION"), eq("900"), anyString(),
                eq("image/jpeg"), eq(100L), eq(HASH), eq(true), eq("private"), anyString(), any())).thenReturn(9001L);
        when(storage.getPresignedPutUrl(eq("private"), anyString(), eq(300), eq("image/jpeg")))
                .thenReturn("http://127.0.0.1:9000/private/staging");

        assertEquals(9001L, service.createTicket(merchant, request).getFileId());
        ArgumentCaptor<AftersaleFileContextRequest> check = ArgumentCaptor.forClass(AftersaleFileContextRequest.class);
        verify(aftersaleContext).authorize(check.capture());
        assertEquals("900", check.getValue().getAftersaleId()); assertEquals("UPLOAD", check.getValue().getAction());
        assertEquals(1, check.getValue().getOperatorSysType()); assertEquals(8L, check.getValue().getOperatorUserId());
        assertEquals(99L, check.getValue().getOperatorTenantId());

        UserInfoInTokenBO consumer = identity(0, null);
        assertThrows(ApiV1Exception.class, () -> service.createTicket(consumer, request));
    }

    @Test
    void inspectionUploadFailsClosedWhenOrderCannotConfirmTheContext() {
        UserInfoInTokenBO merchant = identity(1, 99L); merchant.setUserId(8L);
        FileCreateRequest request = new FileCreateRequest(); request.setScene("AFTERSALE_INSPECTION");
        request.setContextId("900"); request.setFileName("return-proof.jpg"); request.setContentType("image/jpeg");
        request.setSize(100L); request.setSha256(HASH);
        when(aftersaleContext.authorize(any(AftersaleFileContextRequest.class))).thenThrow(new IllegalStateException("order unavailable"));

        assertEquals("SERVICE_UNAVAILABLE", assertThrows(ApiV1Exception.class,
                () -> service.createTicket(merchant, request)).getCode());
        verify(mapper, never()).insert(anyInt(), anyLong(), any(), anyString(), any(), anyString(), anyString(),
                anyLong(), anyString(), anyBoolean(), anyString(), anyString(), any());
        verifyNoInteractions(storage);
    }

    @Test
    void inspectionClaimChecksContextAndReadyPrivateScanAndClaimBlocksOrdinaryDelete() {
        FileAsset source = inspectionAsset("READY", "private-inspection", "900", 99L, 80L);
        when(mapper.find(1L, true)).thenReturn(source);
        when(mapper.findIncludingDeleted(1L, true)).thenReturn(source);
        when(mapper.activeReferences(1L)).thenReturn(1);
        when(aftersaleContext.authorize(any(AftersaleFileContextRequest.class))).thenReturn(ServerResponseEntity.success(true));
        FileReferenceRequest request = reference(List.of(1L)); request.setScene("AFTERSALE_INSPECTION");
        request.setReferenceType("ORDER_AFTERSALE_INSPECTION"); request.setReferenceId("900"); request.setContextId("900");
        request.setOwnerSysType(1); request.setOwnerUserId(8L); request.setTenantId(99L);
        request.setOperatorSysType(1); request.setOperatorUserId(8L); request.setOperatorTenantId(99L);

        List<FileReferenceVO> result = service.claimReferences(request);

        assertEquals("900", result.get(0).getContextId()); assertEquals("CLEAN", result.get(0).getScanState());
        verify(mapper).claim(1L, "ORDER_AFTERSALE_INSPECTION", "900", 1, 80L, 99L, "AFTERSALE_INSPECTION");
        UserInfoInTokenBO uploader = identity(1, 99L); uploader.setUserId(80L);
        assertEquals("RESOURCE_IN_USE", assertThrows(ApiV1Exception.class, () -> service.delete(uploader, 1L)).getCode());
        verify(mapper, never()).softDelete(1L);

        request.setContextId("901");
        assertThrows(ApiV1Exception.class, () -> service.claimReferences(request));

        request.setContextId("900");
        when(mapper.find(1L, true)).thenReturn(inspectionAsset("PROCESSING", null, "900", 99L, 80L));
        assertEquals("FILE_NOT_READY", assertThrows(ApiV1Exception.class,
                () -> service.claimReferences(request)).getCode());
        verify(mapper, times(1)).claim(1L, "ORDER_AFTERSALE_INSPECTION", "900", 1, 80L, 99L, "AFTERSALE_INSPECTION");
    }

    @Test
    void inspectionUploaderCanReadMetadataAndReplayCompletionThroughTheOwnedReadContext() {
        FileAsset source = inspectionAsset("READY", "private-inspection", "900", 99L, 80L);
        when(mapper.find(1L, false)).thenReturn(source);when(mapper.find(1L, true)).thenReturn(source);
        when(aftersaleContext.authorize(any(AftersaleFileContextRequest.class))).thenReturn(ServerResponseEntity.success(true));
        UserInfoInTokenBO uploader=identity(1,99L);uploader.setUserId(80L);
        assertEquals("READY",service.get(uploader,1L).getStatus());
        FileCompleteRequest complete=new FileCompleteRequest();complete.setSha256(HASH);
        assertEquals("READY",service.complete(uploader,1L,complete,"complete_key_123456").getStatus());
        ArgumentCaptor<AftersaleFileContextRequest> context=ArgumentCaptor.forClass(AftersaleFileContextRequest.class);
        verify(aftersaleContext,times(2)).authorize(context.capture());
        assertTrue(context.getAllValues().stream().allMatch(request -> "OWNED_READ".equals(request.getAction())
                && "1".equals(request.getFileId()) && "900".equals(request.getAftersaleId())));

        UserInfoInTokenBO anotherEmployee=identity(1,99L);anotherEmployee.setUserId(81L);
        assertEquals("NOT_FOUND",assertThrows(ApiV1Exception.class,()->service.get(anotherEmployee,1L)).getCode());
        verify(aftersaleContext,times(2)).authorize(any());
    }

    @Test
    void merchantSignedReadRequiresTheClaimedInspectionContextAndShop() {
        FileAsset source = inspectionAsset("READY", "private-inspection", "900", 99L, 80L);
        when(mapper.find(1L, false)).thenReturn(source);
        when(mapper.hasReference(1L, "ORDER_AFTERSALE_INSPECTION", "900")).thenReturn(true);
        when(aftersaleContext.authorize(any(AftersaleFileContextRequest.class))).thenReturn(ServerResponseEntity.success(true));
        when(storage.getPresignedGetUrl("private", "private-inspection", 300))
                .thenReturn("http://127.0.0.1:9000/private/inspection-read");
        FileReferenceAccessRequest access = new FileReferenceAccessRequest(); access.setFileId(1L);
        access.setReferenceType("ORDER_AFTERSALE_INSPECTION"); access.setReferenceId("900"); access.setContextId("900");
        access.setOperatorSysType(1); access.setOperatorUserId(8L); access.setOperatorTenantId(99L);

        assertEquals("http://127.0.0.1:9000/private/inspection-read", service.privateReferenceUrl(access));
        access.setOperatorTenantId(100L);
        assertThrows(ApiV1Exception.class, () -> service.privateReferenceUrl(access));
        verify(storage, times(1)).getPresignedGetUrl("private", "private-inspection", 300);
    }

    @Test
    void platformInspectionReadRequiresOrderArbitrationAuthorizationAndTheExactStoredReference() {
        FileAsset source=inspectionAsset("READY","private-inspection","900",99L,80L);
        when(mapper.find(1L,false)).thenReturn(source);
        when(mapper.hasReference(1L,"ORDER_AFTERSALE_INSPECTION","900")).thenReturn(true);
        when(aftersaleContext.authorize(any())).thenReturn(ServerResponseEntity.success(true));
        when(storage.getPresignedGetUrl("private","private-inspection",300)).thenReturn("platform-private-url");
        FileReferenceAccessRequest access=new FileReferenceAccessRequest();access.setFileId(1L);
        access.setReferenceType("ORDER_AFTERSALE_INSPECTION");access.setReferenceId("900");access.setContextId("900");
        access.setOperatorSysType(2);access.setOperatorUserId(88L);
        assertEquals("platform-private-url",service.privateReferenceUrl(access));
        verify(aftersaleContext).authorize(argThat(r->r.getOperatorSysType()==2&&r.getOperatorUserId()==88L
                &&r.getOperatorTenantId()==null&&"READ".equals(r.getAction())&&"900".equals(r.getAftersaleId())&&"1".equals(r.getFileId())));
        when(mapper.hasReference(1L,"ORDER_AFTERSALE_INSPECTION","900")).thenReturn(false);
        assertEquals("NOT_FOUND",assertThrows(ApiV1Exception.class,()->service.privateReferenceUrl(access)).getCode());
        verify(storage,times(1)).getPresignedGetUrl(anyString(),anyString(),anyInt());
    }

    @Test
    void platformPrivateReadCannotBorrowAShopIdentityOrIgnoreADeniedCase() {
        FileReferenceAccessRequest access=new FileReferenceAccessRequest();access.setFileId(1L);
        access.setReferenceType("ORDER_AFTERSALE_INSPECTION");access.setReferenceId("900");access.setContextId("900");
        access.setOperatorSysType(2);access.setOperatorUserId(88L);access.setOperatorTenantId(99L);
        assertEquals("NOT_FOUND",assertThrows(ApiV1Exception.class,()->service.privateReferenceUrl(access)).getCode());
        verifyNoInteractions(aftersaleContext);
        access.setOperatorTenantId(null);
        when(aftersaleContext.authorize(any())).thenReturn(ServerResponseEntity.fail("FORBIDDEN","无仲裁权限"));
        assertThrows(ApiV1Exception.class,()->service.privateReferenceUrl(access));
        verify(storage,never()).getPresignedGetUrl(anyString(),anyString(),anyInt());
    }

    @Test
    void referencesLockFilesInStableOrderAndRejectNullIdsBeforeDatabaseWork() {
        FileReferenceRequest request = reference(List.of(2L, 1L));
        when(mapper.find(1L, true)).thenReturn(asset("READY", "image1", EXPIRY));
        FileAsset first = asset("READY", "image2", EXPIRY);
        when(mapper.find(2L, true)).thenReturn(new FileAsset(2L, first.ownerSysType(), first.ownerUserId(), first.tenantId(),
                first.scene(), first.fileName(), first.declaredContentType(), first.contentType(), first.declaredSize(), first.size(),
                first.declaredSha256(), first.sha256(), first.privateFile(), first.status(), first.bucketName(), first.stagingBucket(),
                first.stagingObjectKey(), first.snapshotObjectKey(), first.objectKey(), first.expiresAt(), first.completeKey(),
                first.completeSha256(), first.scanState(), first.failureCode(), first.deletedAt(), first.contextId()));
        assertEquals(2, service.claimReferences(request).size());
        var order = inOrder(mapper);
        order.verify(mapper).find(1L, true);
        order.verify(mapper).claim(eq(1L), anyString(), anyString(), anyInt(), anyLong(), isNull(), anyString());
        order.verify(mapper).find(2L, true);
        request.setFileIds(Arrays.asList(1L, null));
        clearInvocations(mapper);
        assertThrows(ApiV1Exception.class, () -> service.claimReferences(request));
        verifyNoInteractions(mapper);
    }

    @Test
    void fileJsonDoesNotCoerceFractionsStringsBooleansOrOversizedIntegers() throws Exception {
        ObjectMapper json = new ObjectMapper();
        for (String value : List.of("1.5", "\"10\"", "true", "9223372036854775808")) {
            assertThrows(JsonMappingException.class, () -> json.readValue("{\"size\":" + value + "}", FileCreateRequest.class));
        }
        assertThrows(JsonMappingException.class, () -> json.readValue("{\"fileName\":123}", FileCreateRequest.class));
        assertThrows(JsonMappingException.class, () -> json.readValue("{\"sha256\":123}", FileCompleteRequest.class));
        assertEquals(10L, json.readValue("{\"size\":10}", FileCreateRequest.class).getSize());
    }

    @Test
    void productBridgeAllowsAnotherEmployeeInTheSameShopButPublicReadAndDeleteRemainPrivate() {
        FileAsset source = asset("READY", "product-image", EXPIRY);
        FileAsset merchantFile = merchantProduct(source, 99L);
        when(mapper.find(1L, true)).thenReturn(merchantFile);
        when(mapper.find(1L, false)).thenReturn(merchantFile);
        when(mapper.findIncludingDeleted(1L, true)).thenReturn(merchantFile);
        FileReferenceRequest request = reference(List.of(1L));
        request.setScene("PRODUCT"); request.setReferenceType("PRODUCT_IMAGE"); request.setReferenceId("123");
        request.setOwnerSysType(1); request.setOwnerUserId(8L); request.setTenantId(99L);
        assertEquals(1, service.claimReferences(request).size());
        verify(mapper).claim(1L, "PRODUCT_IMAGE", "123", 1, 8L, 99L, "PRODUCT");
        service.releaseReferences(request);
        verify(mapper).release(1L, "PRODUCT_IMAGE", "123");
        UserInfoInTokenBO colleague = identity(1, 99L); colleague.setUserId(8L);
        assertThrows(ApiV1Exception.class, () -> service.get(colleague, 1L));
        assertThrows(ApiV1Exception.class, () -> service.delete(colleague, 1L));
        verify(mapper, never()).softDelete(anyLong());
    }

    @Test
    void productBridgeStillRejectsAnotherShopAndReviewBridgeStillRequiresTheActualOwner() {
        when(mapper.find(1L, true)).thenReturn(merchantProduct(asset("READY", "product-image", EXPIRY), 99L));
        FileReferenceRequest request = reference(List.of(1L));
        request.setScene("PRODUCT"); request.setReferenceType("PRODUCT_IMAGE"); request.setReferenceId("123");
        request.setOwnerSysType(1); request.setOwnerUserId(8L); request.setTenantId(100L);
        assertThrows(ApiV1Exception.class, () -> service.claimReferences(request));
        when(mapper.find(1L, true)).thenReturn(asset("READY", "review-image", EXPIRY));
        FileReferenceRequest review = reference(List.of(1L)); review.setOwnerUserId(8L);
        assertThrows(ApiV1Exception.class, () -> service.claimReferences(review));
        verify(mapper, never()).claim(anyLong(), anyString(), anyString(), anyInt(), anyLong(), any(), anyString());
    }

    @Test
    void consumerAvatarClaimRequiresReadySceneActualOwnerAndAnOwnerBoundReferenceId() {
        FileReferenceRequest request = reference(List.of(1L));
        request.setScene("AVATAR"); request.setReferenceType("USER_AVATAR"); request.setReferenceId("7");
        when(mapper.find(1L, true)).thenReturn(publicAsset("AVATAR",0,7L,"READY"));
        assertEquals("http://127.0.0.1:9000/public/image",service.claimReferences(request).get(0).getUrl());
        verify(mapper).claim(1L,"USER_AVATAR","7",0,7L,null,"AVATAR");
        service.releaseReferences(request); verify(mapper).release(1L,"USER_AVATAR","7");
        when(mapper.find(1L, true)).thenReturn(publicAsset("AVATAR",0,7L,"PROCESSING"));
        assertEquals("FILE_NOT_READY",assertThrows(ApiV1Exception.class,() -> service.claimReferences(request)).getCode());
        when(mapper.find(1L, true)).thenReturn(publicAsset("AVATAR",0,8L,"READY"));
        assertEquals("NOT_FOUND",assertThrows(ApiV1Exception.class,() -> service.claimReferences(request)).getCode());
        clearInvocations(mapper); request.setReferenceId("8");
        assertEquals("VALIDATION_FAILED",assertThrows(ApiV1Exception.class,() -> service.claimReferences(request)).getCode());
        verifyNoInteractions(mapper);
    }

    @Test
    void platformCatalogImagesCanBeUploadedButTheConsumerCannotUseThatScene() {
        FileCreateRequest request = new FileCreateRequest(); request.setScene("SHOP_BANNER"); request.setFileName("catalog.png");
        request.setContentType("image/png"); request.setSize(100L); request.setSha256(HASH);
        when(mapper.insert(eq(2),eq(7L),isNull(),eq("SHOP_BANNER"),isNull(),anyString(),eq("image/png"),eq(100L),
                eq(HASH),eq(false),eq("private"),anyString(),any())).thenReturn(1L);
        when(storage.getPresignedPutUrl(eq("private"),anyString(),eq(300),eq("image/png")))
                .thenReturn("http://127.0.0.1:9000/private/staging");
        assertEquals(1L,service.createTicket(identity(2,null),request).getFileId());
        assertEquals("FORBIDDEN",assertThrows(ApiV1Exception.class,() -> service.createTicket(consumer,request)).getCode());
    }

    @Test
    void platformCatalogImageReferenceDoesNotGrantAnotherPlatformUserOrMerchantAccess() {
        FileReferenceRequest request = reference(List.of(1L)); request.setScene("SHOP_BANNER");
        request.setReferenceType("SHOP_BANNER"); request.setReferenceId("CAT_101"); request.setOwnerSysType(2);
        when(mapper.find(1L,true)).thenReturn(publicAsset("SHOP_BANNER",2,7L,"READY"));
        assertEquals(1,service.claimReferences(request).size());
        request.setOwnerUserId(8L);
        assertEquals("NOT_FOUND",assertThrows(ApiV1Exception.class,() -> service.claimReferences(request)).getCode());
        request.setOwnerUserId(7L); request.setOwnerSysType(1); request.setTenantId(99L);
        assertEquals("NOT_FOUND",assertThrows(ApiV1Exception.class,() -> service.claimReferences(request)).getCode());
        request.setOwnerSysType(2); request.setTenantId(99L);
        assertEquals("VALIDATION_FAILED",assertThrows(ApiV1Exception.class,() -> service.claimReferences(request)).getCode());
        verify(mapper,times(1)).claim(anyLong(),anyString(),anyString(),anyInt(),anyLong(),any(),anyString());
    }

    private static FileAsset publicAsset(String scene,int sysType,long owner,String status) {
        return new FileAsset(1L,sysType,owner,null,scene,"image.png","image/png","image/png",8L,8L,HASH,HASH,
                false,status,"public","private","staging","snapshot","image",EXPIRY,"complete_key_123456",HASH,"CLEAN",null,null,null);
    }

    private static FileAsset merchantProduct(FileAsset source, long tenantId) {
        return new FileAsset(source.fileId(), 1, source.ownerUserId(), tenantId, "PRODUCT", source.fileName(),
                source.declaredContentType(), source.contentType(), source.declaredSize(), source.size(),
                source.declaredSha256(), source.sha256(), source.privateFile(), source.status(), source.bucketName(),
                source.stagingBucket(), source.stagingObjectKey(), source.snapshotObjectKey(), source.objectKey(),
                source.expiresAt(), source.completeKey(), source.completeSha256(), source.scanState(), source.failureCode(), source.deletedAt(), source.contextId());
    }

    private static UserInfoInTokenBO identity(int sysType, Long tenantId) {
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setUserId(7L); identity.setSysType(sysType); identity.setTenantId(tenantId);
        return identity;
    }

    private static FileReferenceRequest reference(List<Long> ids) {
        FileReferenceRequest request = new FileReferenceRequest();
        request.setFileIds(ids); request.setReferenceType("PRODUCT_REVIEW"); request.setReferenceId("review_1");
        request.setOwnerSysType(0); request.setOwnerUserId(7L); request.setScene("REVIEW");
        return request;
    }

    private static FileAsset asset(String status, String objectKey, Timestamp expiry) {
        return new FileAsset(1L, 0, 7L, null, "REVIEW", "photo.png", "image/png", "image/png", 8L, 8L,
                HASH, HASH, false, status, "public", "private", "staging", "snapshot", objectKey, expiry,
                "complete_key_123456", HASH, "PENDING", null, null, null);
    }

    private static FileAsset privateReadyAsset() {
        return new FileAsset(1L, 0, 7L, null, "AFTERSALE", "proof.pdf", "application/pdf", "application/pdf",
                8L, 8L, HASH, HASH, true, "READY", "private", "private", "staging", "snapshot",
                "private-object", EXPIRY, "complete_key_123456", HASH, "CLEAN", null, null, null);
    }

    private static FileAsset inspectionAsset(String status, String objectKey, String contextId, long tenantId, long uploaderId) {
        return new FileAsset(1L, 1, uploaderId, tenantId, "AFTERSALE_INSPECTION", "return-proof.jpg", "image/jpeg", "image/jpeg",
                100L, 100L, HASH, HASH, true, status, "private", "private", "staging", "snapshot", objectKey,
                EXPIRY, "complete_key_123456", HASH, "CLEAN", null, null, contextId);
    }
}
