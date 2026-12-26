package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.biz.dto.FileReferenceAccessRequest;
import com.mall4j.cloud.api.biz.dto.FileReferenceRequest;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import com.mall4j.cloud.api.biz.vo.FileReferenceVO;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.multishop.feign.ShopDetailFeignClient;
import com.mall4j.cloud.api.multishop.vo.ShopReturnAddressVO;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.dto.app.AftersaleApplyRequest;
import com.mall4j.cloud.order.dto.app.ReasonInput;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.mapper.ConsumerOrderQueryMapper;
import com.mall4j.cloud.order.mapper.OrderItemRefundTotal;
import com.mall4j.cloud.order.mapper.OrderShippingMapper;
import com.mall4j.cloud.order.model.AftersaleEntity;
import com.mall4j.cloud.order.model.AftersaleEventEntity;
import com.mall4j.cloud.order.model.AftersaleFileEntity;
import com.mall4j.cloud.order.model.AftersaleItemEntity;
import com.mall4j.cloud.order.model.AftersaleReturnEntity;
import com.mall4j.cloud.order.model.CheckoutOrderOperation;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderItem;
import com.mall4j.cloud.order.model.OrderItemSettlementSnapshot;
import com.mall4j.cloud.order.model.OrderShipment;
import com.mall4j.cloud.order.model.OrderSettlementSnapshot;
import com.mall4j.cloud.order.vo.app.AftersaleEligibilityVO;
import com.mall4j.cloud.order.vo.app.AftersaleVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import io.seata.core.context.RootContext;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConsumerAftersaleServiceTest {
    private static final long USER_ID = 7L;
    private static final long ORDER_ID = 900L;
    private static final String APPLY_PATH = "/mall4cloud_order/a/aftersales";
    private static final String KEY = "after-sale-key-0001";

    @Mock private ConsumerOrderQueryService consumerOrderQueryService;
    @Mock private ConsumerOrderQueryMapper orderQueryMapper;
    @Mock private AftersaleMapper aftersaleMapper;
    @Mock private CheckoutMapper checkoutMapper;
    @Mock private SegmentFeignClient segmentFeignClient;
    @Mock private FileReferenceFeignClient fileReferenceFeignClient;
    @Mock private OrderShippingMapper orderShippingMapper;
    @Mock private ShopDetailFeignClient shopDetailFeignClient;

    private ConsumerAftersaleService service;
    private UserInfoInTokenBO identity;
    private Order order;
    private List<OrderItem> orderItems;

    @BeforeEach
    void setUp() {
        service = new ConsumerAftersaleService(consumerOrderQueryService, orderQueryMapper, aftersaleMapper,
                checkoutMapper, segmentFeignClient, fileReferenceFeignClient, orderShippingMapper,
                shopDetailFeignClient, new ObjectMapper());
        org.springframework.test.util.ReflectionTestUtils.setField(service,"consumerMessages",mock(ConsumerMessageOutbox.class));
        identity = new UserInfoInTokenBO(); identity.setUserId(USER_ID); identity.setSysType(0);
        lenient().when(consumerOrderQueryService.requireConsumerUserId(identity)).thenReturn(USER_ID);
        lenient().when(aftersaleMapper.lockFulfillmentGuard(anyLong())).thenAnswer(call -> call.getArgument(0));
        order = new Order(); order.setOrderId(ORDER_ID); order.setUserId(USER_ID); order.setShopId(200L);
        order.setStatus(5); order.setIsPayed(1); order.setVersion(4L);
        order.setFinallyTime(Date.from(Instant.now())); order.setDeliveryType(1); order.setDeleteStatus(0);
        orderItems = List.of(item(701L, 4, 27_800L), item(702L, 1, 7_200L));
    }

    @Test void unpaidEligibilityReturnsExplicitDisabledLinesWithoutInventingPaidMoney() {
        order.setStatus(1);order.setIsPayed(0);order.setFinallyTime(null);
        when(orderQueryMapper.selectOwnedOrder(ORDER_ID, USER_ID)).thenReturn(order);
        when(orderQueryMapper.selectOwnedOrderItems(List.of(ORDER_ID), USER_ID)).thenReturn(orderItems);
        var result=service.eligibility(identity,"900");
        assertNull(result.getDeadline());assertEquals(2,result.getItems().size());
        assertTrue(result.getItems().stream().allMatch(item -> item.allowedTypes().isEmpty() && item.refundableFee()==0 && item.unavailableReason()!=null));
        verifyNoInteractions(checkoutMapper);
    }
    @Test void paidEligibilityWithMissingEvidenceIsUnavailableInsteadOfAZeroBalance() {
        when(orderQueryMapper.selectOwnedOrder(ORDER_ID, USER_ID)).thenReturn(order);
        when(orderQueryMapper.selectOwnedOrderItems(List.of(ORDER_ID), USER_ID)).thenReturn(orderItems);
        var result=service.eligibility(identity,"900");
        assertTrue(result.getItems().stream().allMatch(item -> item.refundableFee()==null && item.refundableQuantity()==null
                && item.allowedTypes().isEmpty() && item.unavailableReason()!=null));
    }
    @Test
    void eligibilitySubtractsSuccessfulAndUnknownHoldsPerLineAndKeepsSiblingLineIndependent() {
        stubFinancial(orderItems, List.of(refund(701L, 5_000L, 1, 3_000L, 1)));
        when(orderQueryMapper.selectOwnedOrder(ORDER_ID, USER_ID)).thenReturn(order);
        when(orderQueryMapper.selectOwnedOrderItems(List.of(ORDER_ID), USER_ID)).thenReturn(orderItems);

        AftersaleEligibilityVO result = service.eligibility(identity, "900");

        assertEquals(19_800L, result.getItems().get(0).refundableFee());
        assertEquals(2, result.getItems().get(0).refundableQuantity());
        assertEquals(7_200L, result.getItems().get(1).refundableFee());
        assertEquals(1, result.getItems().get(1).refundableQuantity());
        assertEquals(List.of("REFUND_ONLY"), result.getItems().get(0).allowedTypes());
        assertFalse(result.getItems().get(0).sevenDayEligible());
    }

    @Test
    void sevenDayEligibilityUsesOnlyCompletePurchaseSnapshotAndTheReceiptWindow() {
        order.setStatus(5);
        order.setFinallyTime(Date.from(Instant.now().minusSeconds(167L * 60 * 60)));
        stubFinancial(orderItems, List.of(), Map.of(701L, eligiblePolicySnapshot()));
        when(orderShippingMapper.getShipment(ORDER_ID, 200L)).thenReturn(new OrderShipment());
        when(shopDetailFeignClient.getReturnAddressByShopId(200L)).thenReturn(ServerResponseEntity.success(returnAddress()));
        when(orderQueryMapper.selectOwnedOrder(ORDER_ID, USER_ID)).thenReturn(order);
        when(orderQueryMapper.selectOwnedOrderItems(List.of(ORDER_ID), USER_ID)).thenReturn(orderItems);

        AftersaleEligibilityVO withinWindow = service.eligibility(identity, "900");

        assertTrue(withinWindow.getItems().get(0).sevenDayEligible());
        assertFalse(withinWindow.getItems().get(1).sevenDayEligible(), "missing purchase evidence cannot be inferred from current settings");

        order.setFinallyTime(Date.from(Instant.now().minusSeconds(169L * 60 * 60)));
        AftersaleEligibilityVO expired = service.eligibility(identity, "900");
        assertTrue(expired.getItems().stream().noneMatch(AftersaleEligibilityVO.Item::sevenDayEligible));
    }

    @Test
    void sevenDayReturnIsAutoApprovedOnlyAfterPurchasePolicyAndRealReturnAddressAreVerified() {
        order.setStatus(5);
        order.setFinallyTime(Date.from(Instant.now().minusSeconds(3600)));
        stubApplyOrderAndFinancial(List.of(), Map.of(701L, eligiblePolicySnapshot()));
        AftersaleApplyRequest request = request("701", 1, 6_950L);
        request.setType("RETURN_REFUND");
        request.setReasonCode("CHANGE_MIND");
        stubProcessingOperation(KEY, request);
        when(orderShippingMapper.getShipment(ORDER_ID, 200L)).thenReturn(new OrderShipment());
        ShopReturnAddressVO address = returnAddress();
        when(shopDetailFeignClient.getReturnAddressByShopId(200L)).thenReturn(ServerResponseEntity.success(address));
        when(segmentFeignClient.getSegmentId("mall4cloud-order-aftersale"))
                .thenReturn(ServerResponseEntity.success(9207L));
        when(aftersaleMapper.insertApplication(any())).thenReturn(1);
        when(aftersaleMapper.insertItems(anyList())).thenReturn(1);
        when(aftersaleMapper.insertReservations(anyList())).thenReturn(1);
        when(aftersaleMapper.insertReturnSnapshot(eq(9207L), anyString())).thenReturn(1);
        when(aftersaleMapper.insertEvent(any())).thenAnswer(call -> {
            AftersaleEventEntity event = call.getArgument(0); event.setEventId(100L); return 1;
        });
        AftersaleEntity saved = application(9207L, 6_950L); saved.setStatus("WAIT_RETURN"); saved.setType("RETURN_REFUND");
        when(aftersaleMapper.getOwned(9207L, USER_ID)).thenReturn(saved);
        when(aftersaleMapper.listItems(List.of(9207L), USER_ID)).thenReturn(List.of(afterSaleLine(9207L, 701L, 1, 6_950L)));
        when(aftersaleMapper.listFiles(List.of(9207L), USER_ID)).thenReturn(List.of());
        when(aftersaleMapper.listEvents(List.of(9207L))).thenReturn(List.of(event(9207L)));
        when(aftersaleMapper.getReturnInfo(9207L)).thenReturn(null);
        when(aftersaleMapper.hasUnresolvedRefund(9207L)).thenReturn(false);
        when(checkoutMapper.completeOrderOperation(eq(USER_ID), eq(APPLY_PATH), eq(KEY), anyString())).thenReturn(1);

        AftersaleVO result = service.apply(identity, request, KEY);

        assertEquals("WAIT_RETURN", result.getStatus());
        ArgumentCaptor<AftersaleEntity> savedApplication = ArgumentCaptor.forClass(AftersaleEntity.class);
        verify(aftersaleMapper).insertApplication(savedApplication.capture());
        assertEquals("WAIT_RETURN", savedApplication.getValue().getStatus());
        ArgumentCaptor<String> addressSnapshot = ArgumentCaptor.forClass(String.class);
        verify(aftersaleMapper).insertReturnSnapshot(eq(9207L), addressSnapshot.capture());
        assertTrue(addressSnapshot.getValue().contains("真实退货地址"));
        ArgumentCaptor<AftersaleEventEntity> eventCaptor = ArgumentCaptor.forClass(AftersaleEventEntity.class);
        verify(aftersaleMapper).insertEvent(eventCaptor.capture());
        assertEquals("SEVEN_DAY_RETURN_AUTO_APPROVED", eventCaptor.getValue().getCode());
        verify(aftersaleMapper, never()).insertRefundAuthorization(any());
        verify(aftersaleMapper, never()).insertRefundOutbox(any());
    }

    @Test
    void mixedEligibleAndLegacyLinesStayOnTheManualReviewPath() {
        order.setStatus(5);
        order.setFinallyTime(Date.from(Instant.now().minusSeconds(3600)));
        stubApplyOrderAndFinancial(List.of(), Map.of(701L, eligiblePolicySnapshot()));
        AftersaleApplyRequest request = request("701", 1, 6_950L);
        AftersaleApplyRequest.Line second = new AftersaleApplyRequest.Line();
        second.setOrderItemId("702"); second.setQuantity(1); second.setRefundGoodsFee(7_200L);
        request.setItems(List.of(request.getItems().get(0), second));
        request.setType("RETURN_REFUND"); request.setReasonCode("CHANGE_MIND");
        stubProcessingOperation(KEY, request);
        when(orderShippingMapper.getShipment(ORDER_ID, 200L)).thenReturn(new OrderShipment());
        ShopReturnAddressVO address = new ShopReturnAddressVO(); address.setShopId(200L); address.setAddrId(8100L);
        when(shopDetailFeignClient.getReturnAddressByShopId(200L)).thenReturn(ServerResponseEntity.success(address));
        when(segmentFeignClient.getSegmentId("mall4cloud-order-aftersale"))
                .thenReturn(ServerResponseEntity.success(9210L));
        when(aftersaleMapper.insertApplication(any())).thenReturn(1);
        when(aftersaleMapper.insertItems(anyList())).thenReturn(2);
        when(aftersaleMapper.insertReservations(anyList())).thenReturn(2);
        when(aftersaleMapper.insertEvent(any())).thenAnswer(call -> {
            AftersaleEventEntity event = call.getArgument(0); event.setEventId(100L); return 1;
        });
        AftersaleEntity saved = application(9210L, 14_150L); saved.setType("RETURN_REFUND");
        when(aftersaleMapper.getOwned(9210L, USER_ID)).thenReturn(saved);
        when(aftersaleMapper.listItems(List.of(9210L), USER_ID)).thenReturn(List.of(
                afterSaleLine(9210L, 701L, 1, 6_950L), afterSaleLine(9210L, 702L, 1, 7_200L)));
        when(aftersaleMapper.listFiles(List.of(9210L), USER_ID)).thenReturn(List.of());
        when(aftersaleMapper.listEvents(List.of(9210L))).thenReturn(List.of(event(9210L)));
        when(checkoutMapper.completeOrderOperation(eq(USER_ID), eq(APPLY_PATH), eq(KEY), anyString())).thenReturn(1);

        AftersaleVO result = service.apply(identity, request, KEY);

        assertEquals("PENDING_REVIEW", result.getStatus());
        verify(aftersaleMapper, never()).insertReturnSnapshot(anyLong(), anyString());
        verify(aftersaleMapper).insertApplication(argThat(application -> "PENDING_REVIEW".equals(application.getStatus())));
    }

    @Test
    void sevenDayBoundaryIncludesExactly168HoursButNotOneMillisecondLater() {
        Instant receivedAt = Instant.parse("2026-12-01T00:00:00Z");
        assertTrue(ConsumerAftersaleService.withinSevenDayWindow(Date.from(receivedAt), receivedAt.plusSeconds(168L * 60 * 60)));
        assertFalse(ConsumerAftersaleService.withinSevenDayWindow(Date.from(receivedAt), receivedAt.plusSeconds(168L * 60 * 60).plusMillis(1)));
        assertFalse(ConsumerAftersaleService.withinSevenDayWindow(Date.from(receivedAt), receivedAt.minusMillis(1)));
    }

    @Test
    void missingTypeAndReasonAreValidationErrorsBeforeFinancialReads() {
        AftersaleApplyRequest noType = request("701", 1, 6_950L); noType.setType(null);
        stubProcessingOperation(KEY, noType);
        when(orderQueryMapper.selectOwnedOrderForUpdate(ORDER_ID, USER_ID)).thenReturn(order);
        assertEquals("VALIDATION_FAILED", assertThrows(ApiV1Exception.class,
                () -> service.apply(identity, noType, KEY)).getCode());

        String otherKey = "after-sale-key-0002";
        AftersaleApplyRequest noReason = request("701", 1, 6_950L); noReason.setReasonCode(null);
        stubProcessingOperation(otherKey, noReason);
        assertEquals("VALIDATION_FAILED", assertThrows(ApiV1Exception.class,
                () -> service.apply(identity, noReason, otherKey)).getCode());
        verify(checkoutMapper, never()).getPaymentGroupByOrder(anyLong(), anyLong());
        verify(aftersaleMapper, never()).insertApplication(any());
    }

    @Test
    void orderWithoutReceiptHasNoInventedSevenDayDeadline() {
        order.setStatus(2); order.setFinallyTime(null);
        stubFinancial(orderItems, List.of());
        when(orderQueryMapper.selectOwnedOrder(ORDER_ID, USER_ID)).thenReturn(order);
        when(orderQueryMapper.selectOwnedOrderItems(List.of(ORDER_ID), USER_ID)).thenReturn(orderItems);

        AftersaleEligibilityVO result = service.eligibility(identity, "900");

        assertNull(result.getDeadline());
        assertNotNull(result.getServerTime());
        assertTrue(result.getItems().stream().noneMatch(AftersaleEligibilityVO.Item::sevenDayEligible));
    }

    @Test
    void afterT01RejectsRequestBeyondRemainingFenAndQuantity() {
        stubApplyOrderAndFinancial(List.of(refund(701L, 5_000L, 1, 3_000L, 1)));
        AftersaleApplyRequest request = request("701", 2, 20_000L);
        stubProcessingOperation(KEY, request);

        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> service.apply(identity, request, KEY));

        assertEquals("REFUND_EXCEEDS_PAID", error.getCode());
        verify(segmentFeignClient, never()).getSegmentId(anyString());
        verify(aftersaleMapper, never()).insertReservations(anyList());
    }

    @Test
    void rejectsUnknownTopLevelAndLineFieldsBeforeRecordingAnApplication() throws Exception {
        AftersaleApplyRequest request = new ObjectMapper().readValue("""
                {"orderId":"900","items":[{"orderItemId":"701","quantity":1,
                  "refundGoodsFee":6950,"clientShopId":"200"}],"type":"REFUND_ONLY",
                  "reasonCode":"QUALITY","description":"","refundFreightFee":0,
                  "evidenceFileIds":[],"version":4,"clientPrice":6950}
                """, AftersaleApplyRequest.class);

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.apply(identity, request, KEY));

        assertEquals("VALIDATION_FAILED", error.getCode());
        verify(checkoutMapper, never()).insertOrderOperation(any());
        verify(aftersaleMapper, never()).insertApplication(any());
    }

    @Test
    void crossUserAndWrongOrderLineAreBothInvisible() {
        AftersaleApplyRequest firstRequest = request("701", 1, 6_950L);
        stubProcessingOperation(KEY, firstRequest);
        when(orderQueryMapper.selectOwnedOrderForUpdate(ORDER_ID, USER_ID)).thenReturn(null);
        ApiV1Exception crossUser = assertThrows(ApiV1Exception.class,
                () -> service.apply(identity, firstRequest, KEY));
        assertEquals("NOT_FOUND", crossUser.getCode());

        String secondKey = "after-sale-key-0002";
        AftersaleApplyRequest wrongLineRequest = request("9999", 1, 1L);
        stubProcessingOperation(secondKey, wrongLineRequest);
        stubApplyOrderAndFinancial(List.of());
        ApiV1Exception wrongLine = assertThrows(ApiV1Exception.class,
                () -> service.apply(identity, wrongLineRequest, secondKey));
        assertEquals("NOT_FOUND", wrongLine.getCode());
        verify(aftersaleMapper, never()).insertApplication(any());
    }

    @Test
    void staleOrderVersionCannotCreateAnAfterSaleApplication() {
        AftersaleApplyRequest request = request("701", 1, 6_950L); request.setVersion(3);
        stubProcessingOperation(KEY, request);
        when(orderQueryMapper.selectOwnedOrderForUpdate(ORDER_ID, USER_ID)).thenReturn(order);

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.apply(identity, request, KEY));

        assertEquals("VERSION_CONFLICT", error.getCode());
        verify(orderQueryMapper, never()).selectOwnedOrderItems(anyList(), anyLong());
        verify(aftersaleMapper, never()).insertApplication(any());
    }

    @Test
    void sameKeyRestoresSameResultAndSameKeyWithChangedBodyConflicts() throws Exception {
        stubApplyOrderAndFinancial(List.of());
        AftersaleApplyRequest request = request("701", 1, 6_950L);
        stubProcessingOperation(KEY, request);
        when(segmentFeignClient.getSegmentId("mall4cloud-order-aftersale"))
                .thenReturn(ServerResponseEntity.success(9201L));
        when(aftersaleMapper.insertApplication(any())).thenReturn(1);
        when(aftersaleMapper.insertItems(anyList())).thenReturn(1);
        when(aftersaleMapper.insertReservations(anyList())).thenReturn(1);
        when(aftersaleMapper.insertEvent(any())).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(100L);return 1;});
        when(aftersaleMapper.getOwned(9201L, USER_ID)).thenReturn(application(9201L, 6_950L));
        when(aftersaleMapper.listItems(List.of(9201L), USER_ID)).thenReturn(List.of(afterSaleLine(9201L, 701L, 1, 6_950L)));
        when(aftersaleMapper.listFiles(List.of(9201L), USER_ID)).thenReturn(List.of());
        when(aftersaleMapper.listEvents(List.of(9201L))).thenReturn(List.of(event(9201L)));
        when(checkoutMapper.completeOrderOperation(eq(USER_ID), eq(APPLY_PATH), eq(KEY), anyString())).thenReturn(1);

        AftersaleVO first = service.apply(identity, request, KEY);
        ArgumentCaptor<CheckoutOrderOperation> operationCaptor = ArgumentCaptor.forClass(CheckoutOrderOperation.class);
        verify(checkoutMapper).insertOrderOperation(operationCaptor.capture());
        CheckoutOrderOperation completed = new CheckoutOrderOperation();
        completed.setRequestDigest(operationCaptor.getValue().getRequestDigest());
        completed.setStatus("COMPLETED");
        completed.setResultJson(new ObjectMapper().writeValueAsString(first));
        when(checkoutMapper.lockOrderOperation(USER_ID, APPLY_PATH, KEY)).thenReturn(completed);

        AftersaleVO replay = service.apply(identity, request, KEY);
        assertEquals(first.getAftersaleId(), replay.getAftersaleId());
        verify(segmentFeignClient, times(1)).getSegmentId("mall4cloud-order-aftersale");
        verify(aftersaleMapper, times(1)).insertApplication(any());

        request.setDescription("body changed under same key");
        ApiV1Exception conflict = assertThrows(ApiV1Exception.class, () -> service.apply(identity, request, KEY));
        assertEquals("IDEMPOTENCY_CONFLICT", conflict.getCode());
    }

    @Test
    void cancelReplaysTheStoredResultAndRejectsAChangedBodyUnderTheSameKey() throws Exception {
        String path = APPLY_PATH + "/9205/cancel";
        ReasonInput reason = new ReasonInput(); reason.setVersion(2); reason.setReason("重复申请");
        AftersaleVO savedResult = new AftersaleVO(); savedResult.setAftersaleId("9205");
        savedResult.setStatus("CLOSED"); savedResult.setEvidence(List.of());
        CheckoutOrderOperation completed = new CheckoutOrderOperation();
        completed.setRequestDigest(cancelDigest(path, reason)); completed.setStatus("COMPLETED");
        completed.setResultJson(new ObjectMapper().writeValueAsString(savedResult));
        when(checkoutMapper.lockOrderOperation(USER_ID, path, KEY)).thenReturn(completed);

        AftersaleVO replay = service.cancel(identity, "9205", KEY, reason);
        assertEquals("CLOSED", replay.getStatus());
        verify(aftersaleMapper, never()).closePending(anyLong(), anyLong(), anyInt());

        reason.setReason("改了撤销原因");
        ApiV1Exception conflict = assertThrows(ApiV1Exception.class,
                () -> service.cancel(identity, "9205", KEY, reason));
        assertEquals("IDEMPOTENCY_CONFLICT", conflict.getCode());
    }

    @Test
    void evidenceIsClaimedForTheAuthenticatedConsumerAndReturnedWithPrivateLink() {
        stubApplyOrderAndFinancial(List.of());
        AftersaleApplyRequest request = request("701", 1, 6_950L); request.setEvidenceFileIds(List.of("9401"));
        stubProcessingOperation(KEY, request);
        when(segmentFeignClient.getSegmentId("mall4cloud-order-aftersale"))
                .thenReturn(ServerResponseEntity.success(9202L));
        FileReferenceVO file = new FileReferenceVO(); file.setFileId(9401L); file.setScene("AFTERSALE");
        file.setStatus("READY"); file.setContentType("image/jpeg"); file.setSize(10L * 1024L * 1024L);
        when(fileReferenceFeignClient.claim(any())).thenReturn(ServerResponseEntity.success(List.of(file)));
        when(fileReferenceFeignClient.signedRead(any())).thenReturn(ServerResponseEntity.success("https://files.example/signed"));
        when(aftersaleMapper.insertApplication(any())).thenReturn(1);
        when(aftersaleMapper.insertItems(anyList())).thenReturn(1);
        when(aftersaleMapper.insertReservations(anyList())).thenReturn(1);
        when(aftersaleMapper.insertFiles(anyList())).thenReturn(1);
        when(aftersaleMapper.insertEvent(any())).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(100L);return 1;});
        AftersaleEntity application = application(9202L, 6_950L);
        when(aftersaleMapper.getOwned(9202L, USER_ID)).thenReturn(application);
        when(aftersaleMapper.listItems(List.of(9202L), USER_ID)).thenReturn(List.of(afterSaleLine(9202L, 701L, 1, 6_950L)));
        AftersaleFileEntity evidence = new AftersaleFileEntity(); evidence.setAftersaleId(9202L); evidence.setFileId(9401L);
        evidence.setUserId(USER_ID); evidence.setReferenceId("af_evidence_ref");
        evidence.setContentType("image/jpeg"); evidence.setSize(10L * 1024L * 1024L);
        when(aftersaleMapper.listFiles(List.of(9202L), USER_ID)).thenReturn(List.of(evidence));
        when(aftersaleMapper.listEvents(List.of(9202L))).thenReturn(List.of(event(9202L)));
        when(checkoutMapper.completeOrderOperation(eq(USER_ID), eq(APPLY_PATH), eq(KEY), anyString())).thenReturn(1);

        AftersaleVO result = service.apply(identity, request, KEY);

        assertEquals("9401", result.getEvidence().get(0).fileId());
        assertEquals("https://files.example/signed", result.getEvidence().get(0).url());
        assertEquals(10L * 1024L * 1024L, result.getEvidence().get(0).size());
        ArgumentCaptor<FileReferenceRequest> claimCaptor = ArgumentCaptor.forClass(FileReferenceRequest.class);
        verify(fileReferenceFeignClient).claim(claimCaptor.capture());
        assertEquals(List.of(9401L), claimCaptor.getValue().getFileIds());
        assertEquals("AFTERSALE", claimCaptor.getValue().getScene());
        assertEquals("ORDER_AFTERSALE", claimCaptor.getValue().getReferenceType());
        assertEquals(0, claimCaptor.getValue().getOwnerSysType());
        assertEquals(USER_ID, claimCaptor.getValue().getOwnerUserId());
        assertNull(claimCaptor.getValue().getTenantId());
    }

    @Test
    void consumerAftersaleEvidenceRejectsWebpAndNeverPersistsAnUnapprovedReference() {
        AftersaleApplyRequest request = request("701", 1, 6_950L); request.setEvidenceFileIds(List.of("9404"));
        stubApplyOrderAndFinancial(List.of()); stubProcessingOperation(KEY, request);
        when(segmentFeignClient.getSegmentId("mall4cloud-order-aftersale"))
                .thenReturn(ServerResponseEntity.success(9208L));
        FileReferenceVO file = new FileReferenceVO(); file.setFileId(9404L); file.setScene("AFTERSALE");
        file.setStatus("READY"); file.setContentType("image/webp"); file.setSize(20_000L);
        when(fileReferenceFeignClient.claim(any())).thenReturn(ServerResponseEntity.success(List.of(file)));

        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> service.apply(identity, request, KEY));

        assertEquals("FILE_NOT_READY", error.getCode());
        verify(aftersaleMapper, never()).insertApplication(any());
        verify(fileReferenceFeignClient).release(any());
    }

    @Test
    void consumerAftersaleEvidenceRejectsFilesLargerThanTenMib() {
        AftersaleApplyRequest request = request("701", 1, 6_950L); request.setEvidenceFileIds(List.of("9405"));
        stubApplyOrderAndFinancial(List.of()); stubProcessingOperation(KEY, request);
        when(segmentFeignClient.getSegmentId("mall4cloud-order-aftersale"))
                .thenReturn(ServerResponseEntity.success(9209L));
        FileReferenceVO file = new FileReferenceVO(); file.setFileId(9405L); file.setScene("AFTERSALE");
        file.setStatus("READY"); file.setContentType("image/jpeg"); file.setSize(10L * 1024L * 1024L + 1L);
        when(fileReferenceFeignClient.claim(any())).thenReturn(ServerResponseEntity.success(List.of(file)));

        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> service.apply(identity, request, KEY));

        assertEquals("FILE_NOT_READY", error.getCode());
        verify(aftersaleMapper, never()).insertApplication(any());
        verify(fileReferenceFeignClient).release(any());
    }

    @Test
    void merchantInspectionClaimUsesTrustedShopContextAndRetainsReferencesOnUnknownFailure() {
        UserInfoInTokenBO merchant = new UserInfoInTokenBO(); merchant.setUserId(44L); merchant.setSysType(1); merchant.setTenantId(200L);
        RootContext.bind("merchant-inspection-test-xid");
        FileReferenceVO file = new FileReferenceVO(); file.setFileId(9402L); file.setScene("AFTERSALE_INSPECTION");
        file.setStatus("READY"); file.setScanState("CLEAN"); file.setPrivateFile(true); file.setContextId("900");
        file.setContentType("image/jpeg"); file.setSize(32_000L);
        when(fileReferenceFeignClient.claim(any())).thenReturn(ServerResponseEntity.success(List.of(file)));

        assertEquals(9402L, service.claimInspectionEvidence(merchant, 900L, List.of("9402")).get(0).getFileId());
        ArgumentCaptor<FileReferenceRequest> request = ArgumentCaptor.forClass(FileReferenceRequest.class);
        verify(fileReferenceFeignClient).claim(request.capture());
        assertEquals("AFTERSALE_INSPECTION", request.getValue().getScene());
        assertEquals("ORDER_AFTERSALE_INSPECTION", request.getValue().getReferenceType());
        assertEquals("900", request.getValue().getContextId()); assertEquals(44L, request.getValue().getOperatorUserId());
        verify(fileReferenceFeignClient, never()).release(any());

        file.setScanState("INFECTED");
        when(fileReferenceFeignClient.claim(any())).thenReturn(ServerResponseEntity.success(List.of(file)));
        assertEquals("FILE_NOT_READY", assertThrows(ApiV1Exception.class,
                () -> service.claimInspectionEvidence(merchant, 900L, List.of("9402"))).getCode());
        verify(fileReferenceFeignClient, never()).release(any());
        RootContext.unbind();
    }

    @Test
    void merchantInspectionClaimTimeoutIsUnknownAndNeverCompensatesByReleasingTheReference() {
        UserInfoInTokenBO merchant = new UserInfoInTokenBO(); merchant.setUserId(44L); merchant.setSysType(1); merchant.setTenantId(200L);
        RootContext.bind("merchant-inspection-timeout-xid");
        when(fileReferenceFeignClient.claim(any())).thenThrow(new IllegalStateException("remote timeout"));

        assertEquals("SERVICE_UNAVAILABLE", assertThrows(ApiV1Exception.class,
                () -> service.claimInspectionEvidence(merchant, 900L, List.of("9402"))).getCode());
        verify(fileReferenceFeignClient, never()).release(any());
        RootContext.unbind();
    }

    @Test
    void inspectionEvidenceIsMerchantOnlyAndUsesTheCommittedOrderContextForSignedReads() throws Exception {
        UserInfoInTokenBO merchant = new UserInfoInTokenBO(); merchant.setUserId(44L); merchant.setSysType(1); merchant.setTenantId(200L);
        AftersaleEntity application = application(9206L, 6_950L); application.setShopId(200L); application.setType("RETURN_REFUND");
        when(aftersaleMapper.getMerchant(9206L, 200L)).thenReturn(application);
        when(aftersaleMapper.listMerchantItems(List.of(9206L), 200L)).thenReturn(List.of());
        when(aftersaleMapper.listFiles(List.of(9206L), USER_ID)).thenReturn(List.of());
        when(aftersaleMapper.listEvents(List.of(9206L))).thenReturn(List.of());
        AftersaleReturnEntity returnInfo = new AftersaleReturnEntity();
        returnInfo.setInspectionJson("{\"evidenceFileIds\":[\"9403\"],\"evidenceMetadata\":[{\"fileId\":\"9403\",\"contentType\":\"image/png\",\"size\":1234}]}");
        when(aftersaleMapper.getReturnInfo(9206L)).thenReturn(returnInfo);
        when(fileReferenceFeignClient.signedRead(any())).thenReturn(ServerResponseEntity.success("https://files.example/inspection-signed"));

        AftersaleVO result = service.merchantProjection(9206L, 200L, merchant);

        assertEquals("9403", result.getInspectionEvidence().get(0).fileId());
        assertEquals("image/png", result.getInspectionEvidence().get(0).contentType());
        assertEquals(1234L, result.getInspectionEvidence().get(0).size());
        assertEquals("https://files.example/inspection-signed", result.getInspectionEvidence().get(0).url());
        ArgumentCaptor<FileReferenceAccessRequest> access = ArgumentCaptor.forClass(FileReferenceAccessRequest.class);
        verify(fileReferenceFeignClient).signedRead(access.capture());
        assertEquals("9206", access.getValue().getContextId());
        assertEquals(44L, access.getValue().getOperatorUserId());

        AftersaleVO consumerView = new AftersaleVO(); consumerView.setEvidence(List.of());
        assertFalse(new ObjectMapper().writeValueAsString(consumerView).contains("inspectionEvidence"));
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class,
                () -> service.merchantProjection(9206L, 201L, merchant)).getCode());
    }

    @Test
    void cancelClosesOnlyPendingApplicationAndReleasesItsReservedAmounts() {
        String path = APPLY_PATH + "/9203/cancel";
        ReasonInput reason = new ReasonInput(); reason.setVersion(1); reason.setReason("撤销原因");
        CheckoutOrderOperation operation = new CheckoutOrderOperation(); operation.setRequestDigest(cancelDigest(path, reason));
        operation.setStatus("PROCESSING");
        when(checkoutMapper.lockOrderOperation(USER_ID, path, KEY)).thenReturn(operation);
        when(aftersaleMapper.lockOwned(9203L, USER_ID)).thenReturn(application(9203L, 6_950L));
        when(aftersaleMapper.hasUnresolvedRefund(9203L)).thenReturn(false);
        when(aftersaleMapper.closePending(9203L, USER_ID, 1)).thenReturn(1);
        when(aftersaleMapper.releaseReservations(9203L, USER_ID)).thenReturn(1);
        when(aftersaleMapper.countReserved(9203L, USER_ID)).thenReturn(1, 0);
        when(aftersaleMapper.insertEvent(any())).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(100L);return 1;});
        AftersaleEntity closed = application(9203L, 6_950L); closed.setStatus("CLOSED"); closed.setVersion(2);
        when(aftersaleMapper.getOwned(9203L, USER_ID)).thenReturn(closed);
        when(aftersaleMapper.listItems(List.of(9203L), USER_ID)).thenReturn(List.of(afterSaleLine(9203L, 701L, 1, 6_950L)));
        when(aftersaleMapper.listFiles(List.of(9203L), USER_ID)).thenReturn(List.of());
        when(aftersaleMapper.listEvents(List.of(9203L))).thenReturn(List.of(event(9203L)));
        when(checkoutMapper.completeOrderOperation(eq(USER_ID), eq(path), eq(KEY), anyString())).thenReturn(1);

        AftersaleVO result = service.cancel(identity, "9203", KEY, reason);

        assertEquals("CLOSED", result.getStatus());
        assertTrue(result.getAvailableActions().isEmpty());
        verify(aftersaleMapper).releaseReservations(9203L, USER_ID);
    }

    @Test
    void unknownRefundBlocksCancelWithoutReleasingItsReservation() {
        String path = APPLY_PATH + "/9204/cancel";
        ReasonInput reason = new ReasonInput(); reason.setVersion(1); reason.setReason("撤销原因");
        CheckoutOrderOperation operation = new CheckoutOrderOperation(); operation.setRequestDigest(cancelDigest(path, reason));
        operation.setStatus("PROCESSING");
        when(checkoutMapper.lockOrderOperation(USER_ID, path, KEY)).thenReturn(operation);
        when(aftersaleMapper.lockOwned(9204L, USER_ID)).thenReturn(application(9204L, 6_950L));
        when(aftersaleMapper.hasUnresolvedRefund(9204L)).thenReturn(true);

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.cancel(identity, "9204", KEY, reason));

        assertEquals("AFTERSALE_STATE_CONFLICT", error.getCode());
        verify(aftersaleMapper, never()).releaseReservations(anyLong(), anyLong());
    }

    @Test void verifiedZeroCashLineKeepsQuantityRightsAndCannotBeRefundedTwice(){
        orderItems=List.of(item(701L,1,0L));when(orderQueryMapper.selectOwnedOrder(ORDER_ID,USER_ID)).thenReturn(order);when(orderQueryMapper.selectOwnedOrderItems(List.of(ORDER_ID),USER_ID)).thenReturn(orderItems);stubFinancial(orderItems,List.of());
        var eligible=service.eligibility(identity,"900");assertFalse(eligible.getItems().get(0).allowedTypes().isEmpty());assertEquals(0L,eligible.getItems().get(0).refundableFee());
        when(checkoutMapper.getOrderItemRefundTotals(anyList(),eq(USER_ID))).thenReturn(List.of(refund(701L,0L,1,0L,0)));
        assertTrue(service.eligibility(identity,"900").getItems().get(0).allowedTypes().isEmpty());
    }
    private ReasonInput platformReason(){var input=new ReasonInput();input.setVersion(1);input.setReason("请平台复核原售后");return input;}
    private AftersaleEntity platformFixture(String status){
        var input=platformReason();String path=APPLY_PATH+"/9300/platform-review";
        var operation=new CheckoutOrderOperation();operation.setStatus("PROCESSING");operation.setRequestDigest(cancelDigest(path,input));
        lenient().when(checkoutMapper.lockOrderOperation(USER_ID,path,KEY)).thenReturn(operation);
        var after=application(9300L,27800L);after.setStatus(status);
        lenient().when(aftersaleMapper.getOwned(9300L,USER_ID)).thenReturn(after);
        lenient().when(aftersaleMapper.lockOwned(9300L,USER_ID)).thenReturn(after);
        lenient().when(orderQueryMapper.selectOwnedOrderForUpdate(ORDER_ID,USER_ID)).thenReturn(order);
        lenient().when(aftersaleMapper.listItems(List.of(9300L),USER_ID)).thenReturn(List.of(afterSaleLine(9300L,701L,4,27800L)));
        return after;
    }
    private void platformTransition(AftersaleEntity after){
        when(aftersaleMapper.changeStatus(eq(9300L),eq(200L),eq(1),anyString(),eq("PLATFORM_PENDING"),isNull(),isNull(),isNull())).thenAnswer(call->{after.setStatus("PLATFORM_PENDING");after.setVersion(2);return 1;});
        when(aftersaleMapper.insertEvent(any())).thenAnswer(call->{call.<AftersaleEventEntity>getArgument(0).setEventId(99L);return 1;});
        when(checkoutMapper.completeOrderOperation(anyLong(),anyString(),anyString(),anyString())).thenReturn(1);
    }
    @Test void pendingPlatformRequestKeepsItsExistingRefundReservation(){
        var after=platformFixture("PENDING_REVIEW");when(aftersaleMapper.countReserved(9300L,USER_ID)).thenReturn(1);platformTransition(after);
        assertEquals("PLATFORM_PENDING",service.requestPlatform(identity,"9300",KEY,platformReason()).getStatus());
        verify(aftersaleMapper,never()).releaseReservations(anyLong(),anyLong());verify(aftersaleMapper,never()).restoreReleasedReservations(anyLong(),anyLong());
    }
    @Test void rejectedMerchantDecisionCanReclaimOnlyTheOriginalAvailableAmounts(){
        var after=platformFixture("REJECTED");when(orderQueryMapper.selectOwnedOrderItems(List.of(ORDER_ID),USER_ID)).thenReturn(orderItems);stubFinancial(orderItems,List.of());
        when(aftersaleMapper.restoreReleasedReservations(9300L,USER_ID)).thenReturn(1);platformTransition(after);
        assertEquals("PLATFORM_PENDING",service.requestPlatform(identity,"9300",KEY,platformReason()).getStatus());verify(aftersaleMapper).restoreReleasedReservations(9300L,USER_ID);
    }
    @Test void anotherApplicationHoldingTheAmountPreventsReopeningRejectedRights(){
        platformFixture("REJECTED");when(orderQueryMapper.selectOwnedOrderItems(List.of(ORDER_ID),USER_ID)).thenReturn(orderItems);stubFinancial(orderItems,List.of(refund(701L,0,0,27800,4)));
        assertEquals("REFUND_QUANTITY_EXCEEDED",assertThrows(ApiV1Exception.class,()->service.requestPlatform(identity,"9300",KEY,platformReason())).getCode());verify(aftersaleMapper,never()).restoreReleasedReservations(anyLong(),anyLong());
    }
    @Test void finalPlatformDecisionCannotBeReopenedAsAMerchantRejection(){
        platformFixture("REJECTED");when(aftersaleMapper.hasPlatformDecision(9300L)).thenReturn(true);
        assertEquals("AFTERSALE_STATE_CONFLICT",assertThrows(ApiV1Exception.class,()->service.requestPlatform(identity,"9300",KEY,platformReason())).getCode());verify(aftersaleMapper,never()).restoreReleasedReservations(anyLong(),anyLong());
    }

    private void stubApplyOrderAndFinancial(List<OrderItemRefundTotal> totals) {
        stubApplyOrderAndFinancial(totals, Map.of());
    }

    private void stubApplyOrderAndFinancial(List<OrderItemRefundTotal> totals, Map<Long, String> policySnapshots) {
        when(orderQueryMapper.selectOwnedOrderForUpdate(ORDER_ID, USER_ID)).thenReturn(order);
        when(orderQueryMapper.selectOwnedOrderItems(List.of(ORDER_ID), USER_ID)).thenReturn(orderItems);
        stubFinancial(orderItems, totals, policySnapshots);
    }

    private void stubFinancial(List<OrderItem> items, List<OrderItemRefundTotal> totals) {
        stubFinancial(items, totals, Map.of());
    }

    private void stubFinancial(List<OrderItem> items, List<OrderItemRefundTotal> totals, Map<Long, String> policySnapshots) {
        long goodsFee = items.stream().mapToLong(OrderItem::getSpuTotalAmount).sum();
        CheckoutPaymentGroupVO group = new CheckoutPaymentGroupVO(); group.setStatus("PAID");
        group.setSettlementAttemptId("pay-attempt-1"); group.setOrderPayableFee(goodsFee + 800L);
        when(checkoutMapper.getPaymentGroupByOrder(ORDER_ID, USER_ID)).thenReturn(group);
        OrderSettlementSnapshot orderSnapshot = new OrderSettlementSnapshot(); orderSnapshot.setOrderId(ORDER_ID);
        orderSnapshot.setUserId(USER_ID); orderSnapshot.setShopId(200L); orderSnapshot.setQuoteId("quote-1");
        orderSnapshot.setGoodsFee(goodsFee); orderSnapshot.setDiscountFee(0L); orderSnapshot.setPointsFee(0L);
        orderSnapshot.setFreightFee(800L); orderSnapshot.setPayableFee(goodsFee + 800L);
        orderSnapshot.setSource("SERVER_CHECKOUT_SNAPSHOT");
        when(checkoutMapper.getOrderSettlementSnapshot(ORDER_ID, USER_ID)).thenReturn(orderSnapshot);
        List<OrderItemSettlementSnapshot> allocations = items.stream().map(item -> {
            OrderItemSettlementSnapshot allocation = new OrderItemSettlementSnapshot();
            allocation.setOrderId(ORDER_ID); allocation.setOrderItemId(item.getOrderItemId()); allocation.setUserId(USER_ID);
            allocation.setShopId(200L); allocation.setQuantity(item.getCount()); allocation.setGrossGoodsFee(item.getSpuTotalAmount());
            allocation.setPaidGoodsFee(item.getSpuTotalAmount()); allocation.setQuoteId("quote-1");
            allocation.setReturnPolicySnapshotJson(policySnapshots.get(item.getOrderItemId()));
            allocation.setSource("SERVER_CHECKOUT_SNAPSHOT"); return allocation;
        }).toList();
        when(checkoutMapper.getOrderItemSettlementSnapshots(ORDER_ID, USER_ID)).thenReturn(allocations);
        when(checkoutMapper.getOrderItemRefundTotals(anyList(), eq(USER_ID))).thenReturn(totals);
    }

    private String eligiblePolicySnapshot() {
        return "{\"version\":1,\"source\":\"SERVER_PURCHASE_POLICY\",\"evidenceComplete\":true,"
                + "\"productSupportsSevenDay\":true,\"shopSevenDayPromise\":true,\"effective\":true,"
                + "\"exclusions\":[],\"capturedAt\":\"2026-12-01T00:00:00Z\"}";
    }

    private ShopReturnAddressVO returnAddress() {
        ShopReturnAddressVO address = new ShopReturnAddressVO();
        address.setShopId(200L); address.setAddrId(8100L); address.setVersion(3); address.setConsignee("退货联系人");
        address.setMobile("13800000000"); address.setProvinceId("1"); address.setCityId("2"); address.setAreaId("3");
        address.setProvince("陕西省"); address.setCity("西安市"); address.setArea("长安区"); address.setAddr("真实退货地址");
        return address;
    }

    private void stubProcessingOperation(String key, AftersaleApplyRequest request) {
        CheckoutOrderOperation operation = new CheckoutOrderOperation(); operation.setRequestDigest(digest(request));
        operation.setStatus("PROCESSING");
        when(checkoutMapper.lockOrderOperation(USER_ID, APPLY_PATH, key)).thenReturn(operation);
    }

    private AftersaleApplyRequest request(String lineId, int quantity, long fee) {
        AftersaleApplyRequest request = new AftersaleApplyRequest(); request.setOrderId(String.valueOf(ORDER_ID));
        AftersaleApplyRequest.Line line = new AftersaleApplyRequest.Line();
        line.setOrderItemId(lineId); line.setQuantity(quantity); line.setRefundGoodsFee(fee);
        request.setItems(List.of(line));
        request.setType("REFUND_ONLY"); request.setReasonCode("QUALITY"); request.setDescription("");
        request.setRefundFreightFee(0L); request.setEvidenceFileIds(List.of()); request.setVersion(4);
        return request;
    }

    private OrderItem item(long id, int count, long amount) {
        OrderItem item = new OrderItem(); item.setOrderItemId(id); item.setOrderId(ORDER_ID); item.setUserId(USER_ID);
        item.setShopId(200L); item.setSpuId(400L + id); item.setSkuId(500L + id); item.setCount(count);
        item.setSpuName("商品" + id); item.setPic("https://example.test/p.jpg"); item.setSpuTotalAmount(amount);
        return item;
    }

    private OrderItemRefundTotal refund(long itemId, long refundedFee, int refundedQuantity, long reservedFee, int reservedQuantity) {
        OrderItemRefundTotal total = new OrderItemRefundTotal(); total.setOrderItemId(itemId);
        total.setRefundedFee(refundedFee); total.setRefundedQuantity(refundedQuantity);
        total.setReservedFee(reservedFee); total.setReservedQuantity(reservedQuantity); return total;
    }

    private AftersaleItemEntity afterSaleLine(long aftersaleId, long orderItemId, int quantity, long fee) {
        AftersaleItemEntity item = new AftersaleItemEntity(); item.setAftersaleId(aftersaleId);
        item.setOrderId(ORDER_ID); item.setOrderItemId(orderItemId); item.setUserId(USER_ID);
        item.setQuantity(quantity); item.setRefundGoodsFee(fee); return item;
    }

    private AftersaleEntity application(long id, long fee) {
        AftersaleEntity entity = new AftersaleEntity(); entity.setAftersaleId(id); entity.setOrderId(ORDER_ID);
        entity.setUserId(USER_ID); entity.setShopId(200L); entity.setStatus("PENDING_REVIEW"); entity.setType("REFUND_ONLY");
        entity.setReasonCode("QUALITY"); entity.setDescription(""); entity.setRefundGoodsFee(fee);
        entity.setRefundFreightFee(0L); entity.setVersion(1); entity.setCreateTime(new Date());
        entity.setReviewDeadline(Date.from(Instant.now().plusSeconds(48 * 60 * 60))); return entity;
    }

    private AftersaleEventEntity event(long aftersaleId) {
        AftersaleEventEntity event = new AftersaleEventEntity(); event.setAftersaleId(aftersaleId);
        event.setCode("APPLICATION_SUBMITTED"); event.setTitle("已提交售后申请"); event.setContent("");
        event.setActorType("CONSUMER"); event.setCreateTime(new Date()); return event;
    }

    private String digest(AftersaleApplyRequest request) {
        try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(new ObjectMapper().writeValueAsBytes(request))); }
        catch (Exception ex) { throw new IllegalStateException(ex); }
    }

    private String cancelDigest(String path, ReasonInput request) {
        try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(("POST\n" + path + "\n" + request.getVersion() + "\n" + request.getReason())
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (Exception ex) { throw new IllegalStateException(ex); }
    }
}
