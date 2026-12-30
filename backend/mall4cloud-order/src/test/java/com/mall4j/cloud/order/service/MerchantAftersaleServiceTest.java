package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.multishop.feign.ShopDetailFeignClient;
import com.mall4j.cloud.api.multishop.vo.ShopReturnAddressVO;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.api.order.dto.RefundResultEventDTO;
import com.mall4j.cloud.api.order.dto.AftersaleFileContextRequest;
import com.mall4j.cloud.api.biz.vo.FileReferenceVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.order.dto.merchant.ReturnInspectionInput;
import com.mall4j.cloud.order.dto.merchant.ReviewDecisionInput;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.mapper.ConsumerOrderQueryMapper;
import com.mall4j.cloud.order.mapper.MerchantOrderQueryMapper;
import com.mall4j.cloud.order.mapper.OrderShippingMapper;
import com.mall4j.cloud.order.model.AftersaleEntity;
import com.mall4j.cloud.order.model.AftersaleEventEntity;
import com.mall4j.cloud.order.model.AftersaleItemEntity;
import com.mall4j.cloud.order.model.AftersaleRefundAuthorization;
import com.mall4j.cloud.order.model.AftersaleRefundResultEvent;
import com.mall4j.cloud.order.model.AftersaleRefundOutbox;
import com.mall4j.cloud.order.model.AftersaleRestockOutbox;
import com.mall4j.cloud.order.model.AftersaleReturnEntity;
import com.mall4j.cloud.order.model.CheckoutOrderOperation;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderItem;
import com.mall4j.cloud.order.model.OrderShipment;
import com.mall4j.cloud.order.model.OrderSettlementSnapshot;
import com.mall4j.cloud.order.vo.app.AftersaleVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import io.seata.core.context.RootContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MerchantAftersaleServiceTest {
    private static final long SHOP=200,MERCHANT=20,AFTER=900,ORDER=500,CONSUMER=7;
    private static final String KEY="merchant-after-sale-key-01";
    private static final Instant NOW=Instant.parse("2026-12-02T00:00:00Z");
    @Mock private MerchantOrderQueryService merchantQuery;
    @Mock private MerchantOrderQueryMapper orderMapper;
    @Mock private ConsumerOrderQueryMapper consumerOrderMapper;
    @Mock private CheckoutMapper checkoutMapper;
    @Mock private OrderShippingMapper shippingMapper;
    @Mock private AftersaleMapper aftersaleMapper;
    @Mock private ConsumerAftersaleService projection;
    @Mock private ShopDetailFeignClient shopDetailClient;
    @Mock private MarketingRefundOutboxService marketingRefundOutbox;
    private MerchantAftersaleService service;
    private UserInfoInTokenBO identity;

    @BeforeEach void setup(){
        service=new MerchantAftersaleService(merchantQuery,orderMapper,consumerOrderMapper,checkoutMapper,shippingMapper,
                aftersaleMapper,projection,shopDetailClient,new ObjectMapper(),Clock.fixed(NOW,ZoneOffset.UTC));
        org.springframework.test.util.ReflectionTestUtils.setField(service,"consumerMessages",mock(ConsumerMessageOutbox.class));
        org.springframework.test.util.ReflectionTestUtils.setField(service,"marketingRefundOutbox",marketingRefundOutbox);
        identity=new UserInfoInTokenBO();identity.setUserId(MERCHANT);identity.setSysType(1);identity.setTenantId(SHOP);
        lenient().when(merchantQuery.requireMerchantShop(identity)).thenReturn(SHOP);
        lenient().when(aftersaleMapper.lockFulfillmentGuard(anyLong())).thenAnswer(call->call.getArgument(0));
        lenient().when(aftersaleMapper.getMerchant(AFTER,SHOP)).thenReturn(after("PENDING_REVIEW","REFUND_ONLY"));
    }

    @Test void anotherShopCannotReviewAnAftersaleEvenWithTheSameRoutePermission(){
        ReviewDecisionInput request=review("APPROVE",1,null);
        String path=reviewPath();stubOperation(path,KEY,digest("1\nAPPROVE\nnull"));
        when(aftersaleMapper.getMerchant(AFTER,SHOP)).thenReturn(null);
        ApiV1Exception error=assertThrows(ApiV1Exception.class,()->service.review(identity,Long.toString(AFTER),request,KEY));
        assertEquals("NOT_FOUND",error.getCode());
        verify(aftersaleMapper,never()).changeStatus(anyLong(),anyLong(),anyInt(),anyString(),anyString(),any(),any(),any());
        verify(aftersaleMapper,never()).insertRefundAuthorization(any());
        verify(aftersaleMapper,never()).lockFulfillmentGuard(anyLong());
    }

    @Test void inspectionFileContextIsScopedToAuthenticatedMerchantShopAndReturnStage(){
        when(merchantQuery.requireMerchantShop(any(UserInfoInTokenBO.class))).thenReturn(SHOP);
        AftersaleFileContextRequest request=new AftersaleFileContextRequest();request.setAftersaleId(Long.toString(AFTER));
        request.setAction("UPLOAD");request.setOperatorSysType(1);request.setOperatorUserId(MERCHANT);request.setOperatorTenantId(SHOP);
        when(aftersaleMapper.getMerchant(AFTER,SHOP)).thenReturn(null);
        assertEquals("NOT_FOUND",assertThrows(ApiV1Exception.class,()->service.authorizeInspectionFileContext(request)).getCode());

        when(aftersaleMapper.getMerchant(AFTER,SHOP)).thenReturn(after("PENDING_REVIEW","RETURN_REFUND"));
        assertEquals("AFTERSALE_STATE_CONFLICT",assertThrows(ApiV1Exception.class,()->service.authorizeInspectionFileContext(request)).getCode());

        request.setOperatorSysType(0);
        assertEquals("FORBIDDEN",assertThrows(ApiV1Exception.class,()->service.authorizeInspectionFileContext(request)).getCode());
    }

    @Test void uploaderMetadataReadSurvivesInspectionOnlyForARecordedFile(){
        when(merchantQuery.requireMerchantShop(any(UserInfoInTokenBO.class))).thenReturn(SHOP);
        AftersaleFileContextRequest request=new AftersaleFileContextRequest();request.setAftersaleId(Long.toString(AFTER));
        request.setAction("OWNED_READ");request.setFileId("9401");request.setOperatorSysType(1);
        request.setOperatorUserId(MERCHANT);request.setOperatorTenantId(SHOP);
        when(aftersaleMapper.getMerchant(AFTER,SHOP)).thenReturn(after("RETURNING","RETURN_REFUND"));
        assertTrue(service.authorizeInspectionFileContext(request));

        when(aftersaleMapper.getMerchant(AFTER,SHOP)).thenReturn(after("REFUNDING","RETURN_REFUND"));
        AftersaleReturnEntity inspected=new AftersaleReturnEntity();inspected.setInspectionJson("{\"evidenceFileIds\":[\"9401\"]}");
        when(aftersaleMapper.getReturnInfo(AFTER)).thenReturn(inspected);
        assertTrue(service.authorizeInspectionFileContext(request));
        request.setFileId("9402");
        assertEquals("NOT_FOUND",assertThrows(ApiV1Exception.class,()->service.authorizeInspectionFileContext(request)).getCode());
        request.setAction("UPLOAD");request.setFileId(null);
        assertEquals("AFTERSALE_STATE_CONFLICT",assertThrows(ApiV1Exception.class,()->service.authorizeInspectionFileContext(request)).getCode());
    }

    @Test void inspectionRejectsDuplicateAndOutOfRangeFileIdsBeforeStartingTheOperation(){
        ReturnInspectionInput request=new ReturnInspectionInput();request.setVersion(2);request.setReceived(true);request.setResellable(true);
        request.setEvidenceFileIds(List.of("9401","9401"));
        assertEquals("VALIDATION_FAILED",assertThrows(ApiV1Exception.class,
                ()->service.inspect(identity,Long.toString(AFTER),request,KEY)).getCode());
        request.setEvidenceFileIds(List.of("9223372036854775808"));
        assertEquals("VALIDATION_FAILED",assertThrows(ApiV1Exception.class,
                ()->service.inspect(identity,Long.toString(AFTER),request,KEY)).getCode());
        verify(checkoutMapper,never()).insertOrderOperation(any());
        verify(aftersaleMapper,never()).lockMerchant(anyLong(),anyLong());
        verify(projection,never()).claimInspectionEvidence(any(),anyLong(),any());
    }

    @Test void expiredFortyEightHourReviewMovesToPlatformWithoutCreatingRefund(){
        ReviewDecisionInput request=review("APPROVE",1,null);String path=reviewPath();stubOperation(path,KEY,digest("1\nAPPROVE\nnull"));
        AftersaleEntity row=after("PENDING_REVIEW","REFUND_ONLY");row.setReviewDeadline(Date.from(NOW));
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(row);
        when(aftersaleMapper.moveOverdueToPlatform(AFTER,Date.from(NOW))).thenReturn(1);
        when(aftersaleMapper.insertEvent(any(AftersaleEventEntity.class))).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(100L);return 1;});
        AftersaleVO view=new AftersaleVO();view.setStatus("PLATFORM_PENDING");when(projection.merchantProjection(AFTER,SHOP,identity)).thenReturn(view);
        when(checkoutMapper.completeOrderOperation(eq(MERCHANT),eq(path),eq(KEY),anyString())).thenReturn(1);

        AftersaleVO result=service.review(identity,Long.toString(AFTER),request,KEY);

        assertEquals("PLATFORM_PENDING",result.getStatus());
        verify(aftersaleMapper).moveOverdueToPlatform(AFTER,Date.from(NOW));
        verify(aftersaleMapper,never()).insertRefundAuthorization(any());
        verify(aftersaleMapper,never()).insertRefundOutbox(any());
        verify(aftersaleMapper,never()).changeStatus(anyLong(),anyLong(),anyInt(),anyString(),anyString(),any(),any(),any());
    }

    @Test void possibleSevenDayNoReasonReturnIsNotRejectedWithoutPurchaseTimePolicyEvidence(){
        String path=reviewPath();ReviewDecisionInput request=review("REJECT",1,"商家拒绝");stubOperation(path,KEY,digest("1\nREJECT\n商家拒绝"));
        AftersaleEntity row=after("PENDING_REVIEW","RETURN_REFUND");row.setReasonCode("CHANGE_MIND");row.setReviewDeadline(Date.from(NOW.plusSeconds(3600)));
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(row);
        Order received=new Order();received.setOrderId(ORDER);received.setUserId(CONSUMER);received.setShopId(SHOP);received.setStatus(5);received.setFinallyTime(Date.from(NOW.minusSeconds(168L*60*60)));
        when(orderMapper.selectOrder(ORDER,SHOP)).thenReturn(received);
        when(aftersaleMapper.changeStatus(AFTER,SHOP,1,"PENDING_REVIEW","PLATFORM_PENDING",null,null,null)).thenReturn(1);
        when(aftersaleMapper.insertEvent(any(AftersaleEventEntity.class))).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(100L);return 1;});
        when(checkoutMapper.completeOrderOperation(eq(MERCHANT),eq(path),eq(KEY),anyString())).thenReturn(1);
        AftersaleVO view=new AftersaleVO();view.setStatus("PLATFORM_PENDING");when(projection.merchantProjection(AFTER,SHOP,identity)).thenReturn(view);

        AftersaleVO result=service.review(identity,Long.toString(AFTER),request,KEY);

        assertEquals("PLATFORM_PENDING",result.getStatus());
        verify(aftersaleMapper).changeStatus(AFTER,SHOP,1,"PENDING_REVIEW","PLATFORM_PENDING",null,null,null);
        verify(aftersaleMapper,never()).releaseReservations(AFTER,CONSUMER);
        verify(aftersaleMapper,never()).insertRefundAuthorization(any());
    }

    @Test void exactSevenDayBoundaryStillRequiresPolicyEvidenceAndMerchantCannotRejectIt(){
        String path=reviewPath();ReviewDecisionInput request=review("REJECT",1,"商家拒绝");
        stubOperation(path,KEY,digest("1\nREJECT\n商家拒绝"));
        AftersaleEntity row=after("PENDING_REVIEW","RETURN_REFUND");row.setReasonCode("SIZE");row.setReviewDeadline(Date.from(NOW.plusSeconds(3600)));
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(row);
        Order received=order(5);received.setFinallyTime(Date.from(NOW.minusSeconds(168L*60*60)));
        when(orderMapper.selectOrder(ORDER,SHOP)).thenReturn(received);
        when(aftersaleMapper.changeStatus(AFTER,SHOP,1,"PENDING_REVIEW","PLATFORM_PENDING",null,null,null)).thenReturn(1);
        when(aftersaleMapper.insertEvent(any(AftersaleEventEntity.class))).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(100L);return 1;});
        when(checkoutMapper.completeOrderOperation(eq(MERCHANT),eq(path),eq(KEY),anyString())).thenReturn(1);
        AftersaleVO view=new AftersaleVO();view.setStatus("PLATFORM_PENDING");when(projection.merchantProjection(AFTER,SHOP,identity)).thenReturn(view);

        AftersaleVO result=service.review(identity,Long.toString(AFTER),request,KEY);

        assertEquals("PLATFORM_PENDING",result.getStatus());
        verify(aftersaleMapper,never()).releaseReservations(AFTER,CONSUMER);
        verify(aftersaleMapper,never()).insertRefundAuthorization(any());
    }

    @Test void potentiallyProtectedReturnInTransitWithoutDeliveryTimeIsSentToPlatform(){
        String path=reviewPath();ReviewDecisionInput request=review("REJECT",1,"商家拒绝");
        stubOperation(path,KEY,digest("1\nREJECT\n商家拒绝"));
        AftersaleEntity row=after("PENDING_REVIEW","RETURN_REFUND");row.setReasonCode("CHANGE_MIND");row.setReviewDeadline(Date.from(NOW.plusSeconds(3600)));
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(row);
        Order inTransit=order(3);inTransit.setFinallyTime(null);when(orderMapper.selectOrder(ORDER,SHOP)).thenReturn(inTransit);
        when(shippingMapper.getShipment(ORDER,SHOP)).thenReturn(new OrderShipment());
        when(aftersaleMapper.changeStatus(AFTER,SHOP,1,"PENDING_REVIEW","PLATFORM_PENDING",null,null,null)).thenReturn(1);
        when(aftersaleMapper.insertEvent(any(AftersaleEventEntity.class))).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(100L);return 1;});
        when(checkoutMapper.completeOrderOperation(eq(MERCHANT),eq(path),eq(KEY),anyString())).thenReturn(1);
        AftersaleVO view=new AftersaleVO();view.setStatus("PLATFORM_PENDING");when(projection.merchantProjection(AFTER,SHOP,identity)).thenReturn(view);

        assertEquals("PLATFORM_PENDING",service.review(identity,Long.toString(AFTER),request,KEY).getStatus());
        verify(aftersaleMapper,never()).releaseReservations(AFTER,CONSUMER);
    }

    @Test void justAfterSevenDayDeadlineCanBeRejectedWithARecordedReason(){
        String path=reviewPath();ReviewDecisionInput request=review("REJECT",1,"超过退货期限");
        stubOperation(path,KEY,digest("1\nREJECT\n超过退货期限"));
        AftersaleEntity row=after("PENDING_REVIEW","RETURN_REFUND");row.setReasonCode("CHANGE_MIND");row.setReviewDeadline(Date.from(NOW.plusSeconds(3600)));
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(row);
        Order received=order(5);received.setFinallyTime(Date.from(NOW.minusSeconds(168L*60*60).minusMillis(1)));
        when(orderMapper.selectOrder(ORDER,SHOP)).thenReturn(received);
        when(aftersaleMapper.changeStatus(AFTER,SHOP,1,"PENDING_REVIEW","REJECTED","超过退货期限",null,null)).thenReturn(1);
        when(aftersaleMapper.countReserved(AFTER,CONSUMER)).thenReturn(1);
        when(aftersaleMapper.releaseReservations(AFTER,CONSUMER)).thenReturn(1);
        when(aftersaleMapper.insertEvent(any(AftersaleEventEntity.class))).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(100L);return 1;});
        when(checkoutMapper.completeOrderOperation(eq(MERCHANT),eq(path),eq(KEY),anyString())).thenReturn(1);
        AftersaleVO view=new AftersaleVO();view.setStatus("REJECTED");when(projection.merchantProjection(AFTER,SHOP,identity)).thenReturn(view);

        assertEquals("REJECTED",service.review(identity,Long.toString(AFTER),request,KEY).getStatus());
        verify(aftersaleMapper).releaseReservations(AFTER,CONSUMER);
        verify(aftersaleMapper,never()).insertRefundAuthorization(any());
    }

    @Test void merchantQueueFiltersWithinAuthenticatedShopAndSupportsKeyword(){
        when(aftersaleMapper.pageMerchant(SHOP,"PENDING_REVIEW","900",0,20)).thenReturn(List.of());
        when(aftersaleMapper.countMerchant(SHOP,"900","PENDING_REVIEW")).thenReturn(0L);

        var result=service.page(identity,1,20,"900","PENDING_REVIEW");

        assertEquals(0L,result.getTotal());
        verify(aftersaleMapper).pageMerchant(SHOP,"PENDING_REVIEW","900",0,20);
        verify(aftersaleMapper).countMerchant(SHOP,"900","PENDING_REVIEW");
    }

    @Test void refundApprovalWritesImmutableCashAuthorizationAndDurableOutboxBeforeReturningProcessing(){
        ReviewDecisionInput request=review("APPROVE",1,null);String path=reviewPath();stubOperation(path,KEY,digest("1\nAPPROVE\nnull"));
        AftersaleEntity row=after("PENDING_REVIEW","REFUND_ONLY");row.setReviewDeadline(Date.from(NOW.plusSeconds(3600)));
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(row);
        when(orderMapper.selectOrder(ORDER,SHOP)).thenReturn(order(2));
        when(shippingMapper.getShipment(ORDER,SHOP)).thenReturn(null);
        when(aftersaleMapper.isFullUnshippedRefund(AFTER)).thenReturn(true);
        CheckoutPaymentGroupVO group=new CheckoutPaymentGroupVO();group.setPaymentGroupId("pg-900");group.setStatus("PAID");group.setSettlementAttemptId("attempt-900");group.setOrderPayableFee(1000L);
        when(checkoutMapper.getPaymentGroupByOrder(ORDER,CONSUMER)).thenReturn(group);
        OrderSettlementSnapshot settlement=new OrderSettlementSnapshot();settlement.setOrderId(ORDER);settlement.setUserId(CONSUMER);settlement.setShopId(SHOP);settlement.setQuoteId("quote-900");settlement.setSource("SERVER_CHECKOUT_SNAPSHOT");settlement.setGoodsFee(1000L);settlement.setDiscountFee(0L);settlement.setPointsFee(0L);settlement.setFreightFee(0L);settlement.setPayableFee(1000L);
        when(checkoutMapper.getOrderSettlementSnapshot(ORDER,CONSUMER)).thenReturn(settlement);
        AftersaleItemEntity line=new AftersaleItemEntity();line.setAftersaleId(AFTER);line.setOrderId(ORDER);line.setOrderItemId(701L);line.setUserId(CONSUMER);line.setQuantity(1);line.setRefundGoodsFee(1000L);
        when(aftersaleMapper.listMerchantItems(List.of(AFTER),SHOP)).thenReturn(List.of(line));
        when(aftersaleMapper.insertRefundAuthorization(any())).thenReturn(1);
        when(aftersaleMapper.changeStatus(eq(AFTER),eq(SHOP),eq(1),eq("PENDING_REVIEW"),eq("REFUNDING"),isNull(),isNull(),anyString())).thenReturn(1);
        when(aftersaleMapper.insertRefundOutbox(any())).thenReturn(1);when(aftersaleMapper.insertEvent(any(AftersaleEventEntity.class))).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(100L);return 1;});
        when(checkoutMapper.completeOrderOperation(eq(MERCHANT),eq(path),eq(KEY),anyString())).thenReturn(1);
        AftersaleVO view=new AftersaleVO();view.setStatus("REFUNDING");when(projection.merchantProjection(AFTER,SHOP,identity)).thenReturn(view);

        AftersaleVO result=service.review(identity,Long.toString(AFTER),request,KEY);

        assertEquals("REFUNDING",result.getStatus());
        ArgumentCaptor<AftersaleRefundAuthorization> auth=ArgumentCaptor.forClass(AftersaleRefundAuthorization.class);
        verify(aftersaleMapper).insertRefundAuthorization(auth.capture());
        assertEquals("aftersale:900",auth.getValue().getBusinessKey());assertEquals(1000L,auth.getValue().getAmountFee());
        assertEquals("attempt-900",auth.getValue().getPaymentAttemptId());assertEquals("CNY",auth.getValue().getCurrency());
        ArgumentCaptor<AftersaleRefundOutbox> outbox=ArgumentCaptor.forClass(AftersaleRefundOutbox.class);
        verify(aftersaleMapper).insertRefundOutbox(outbox.capture());assertEquals(auth.getValue().getAuthorizationId(),outbox.getValue().getAuthorizationId());
        verifyNoInteractions(shopDetailClient);
    }

    @Test void returnApprovalCopiesTheCurrentRealShopAddressIntoTheAftersaleSnapshot(){
        ReviewDecisionInput request=review("APPROVE",1,null);String path=reviewPath();stubOperation(path,KEY,digest("1\nAPPROVE\nnull"));
        AftersaleEntity row=after("PENDING_REVIEW","RETURN_REFUND");row.setReviewDeadline(Date.from(NOW.plusSeconds(3600)));
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(row);
        ShopReturnAddressVO address=new ShopReturnAddressVO();address.setAddrId(8100L);address.setShopId(SHOP);address.setVersion(3);address.setConsignee("退货联系人");address.setMobile("13800000000");address.setProvinceId("1");address.setCityId("2");address.setAreaId("3");address.setProvince("陕西省");address.setCity("西安市");address.setArea("长安区");address.setAddr("校内示例退货地址");
        when(shopDetailClient.getReturnAddressByShopId(SHOP)).thenReturn(com.mall4j.cloud.common.response.ServerResponseEntity.success(address));
        when(aftersaleMapper.insertReturnSnapshot(eq(AFTER),anyString())).thenReturn(1);
        when(aftersaleMapper.changeStatus(AFTER,SHOP,1,"PENDING_REVIEW","WAIT_RETURN",null,null,null)).thenReturn(1);
        when(aftersaleMapper.insertEvent(any(AftersaleEventEntity.class))).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(100L);return 1;});
        when(checkoutMapper.completeOrderOperation(eq(MERCHANT),eq(path),eq(KEY),anyString())).thenReturn(1);
        AftersaleVO view=new AftersaleVO();view.setStatus("WAIT_RETURN");when(projection.merchantProjection(AFTER,SHOP,identity)).thenReturn(view);

        AftersaleVO result=service.review(identity,Long.toString(AFTER),request,KEY);

        assertEquals("WAIT_RETURN",result.getStatus());
        ArgumentCaptor<String> snapshot=ArgumentCaptor.forClass(String.class);verify(aftersaleMapper).insertReturnSnapshot(eq(AFTER),snapshot.capture());
        assertTrue(snapshot.getValue().contains("\"addrId\":\"8100\""));assertTrue(snapshot.getValue().contains("校内示例退货地址"));
        verify(aftersaleMapper,never()).insertRefundAuthorization(any());verify(aftersaleMapper,never()).insertRefundOutbox(any());
    }

    @Test void secondReviewWithAnotherKeyCannotRepeatTheFirstVersionDecision(){
        String path=reviewPath(),secondKey="merchant-after-sale-key-02";
        ReviewDecisionInput request=review("APPROVE",1,null);
        stubOperation(path,KEY,digest("1\nAPPROVE\nnull"));stubOperation(path,secondKey,digest("1\nAPPROVE\nnull"));
        AftersaleEntity pending=after("PENDING_REVIEW","RETURN_REFUND");pending.setReviewDeadline(Date.from(NOW.plusSeconds(3600)));
        AftersaleEntity approved=after("WAIT_RETURN","RETURN_REFUND");approved.setVersion(2);
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(pending,approved);
        ShopReturnAddressVO address=new ShopReturnAddressVO();address.setAddrId(8100L);address.setShopId(SHOP);address.setVersion(3);
        address.setConsignee("联系人");address.setMobile("13800000000");address.setProvinceId("1");address.setCityId("2");address.setAreaId("3");
        address.setProvince("陕西省");address.setCity("西安市");address.setArea("长安区");address.setAddr("示例退货地址");
        when(shopDetailClient.getReturnAddressByShopId(SHOP)).thenReturn(com.mall4j.cloud.common.response.ServerResponseEntity.success(address));
        when(aftersaleMapper.insertReturnSnapshot(eq(AFTER),anyString())).thenReturn(1);
        when(aftersaleMapper.changeStatus(AFTER,SHOP,1,"PENDING_REVIEW","WAIT_RETURN",null,null,null)).thenReturn(1);
        when(aftersaleMapper.insertEvent(any(AftersaleEventEntity.class))).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(100L);return 1;});
        when(checkoutMapper.completeOrderOperation(eq(MERCHANT),eq(path),eq(KEY),anyString())).thenReturn(1);
        AftersaleVO view=new AftersaleVO();view.setStatus("WAIT_RETURN");when(projection.merchantProjection(AFTER,SHOP,identity)).thenReturn(view);

        service.review(identity,Long.toString(AFTER),request,KEY);
        ApiV1Exception conflict=assertThrows(ApiV1Exception.class,
                ()->service.review(identity,Long.toString(AFTER),request,secondKey));

        assertEquals("VERSION_CONFLICT",conflict.getCode());
        verify(aftersaleMapper,times(1)).insertReturnSnapshot(eq(AFTER),anyString());
        verify(aftersaleMapper,times(1)).changeStatus(AFTER,SHOP,1,"PENDING_REVIEW","WAIT_RETURN",null,null,null);
    }

    @Test void staleVersionCannotPassMerchantReview(){
        ReviewDecisionInput request=review("APPROVE",2,null);String path=reviewPath();stubOperation(path,KEY,digest("2\nAPPROVE\nnull"));
        AftersaleEntity row=after("PENDING_REVIEW","REFUND_ONLY");row.setReviewDeadline(Date.from(NOW.plusSeconds(3600)));
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(row);
        ApiV1Exception conflict=assertThrows(ApiV1Exception.class,()->service.review(identity,Long.toString(AFTER),request,KEY));
        assertEquals("VERSION_CONFLICT",conflict.getCode());
        var locks=inOrder(aftersaleMapper);
        locks.verify(aftersaleMapper).lockFulfillmentGuard(ORDER);
        locks.verify(aftersaleMapper).lockMerchant(AFTER,SHOP);
        verify(aftersaleMapper,never()).changeStatus(anyLong(),anyLong(),anyInt(),anyString(),anyString(),any(),any(),any());
    }

    @Test void sameIdempotencyKeyCannotBeReusedForChangedReviewBody(){
        String path=reviewPath();stubOperation(path,KEY,digest("1\nAPPROVE\nnull"));
        ReviewDecisionInput changed=review("REJECT",1,"改了审核决定");
        ApiV1Exception conflict=assertThrows(ApiV1Exception.class,()->service.review(identity,Long.toString(AFTER),changed,KEY));
        assertEquals("IDEMPOTENCY_CONFLICT",conflict.getCode());
        verify(aftersaleMapper,never()).lockMerchant(anyLong(),anyLong());
    }

    @Test void sameCompletedIdempotencyKeyRestoresTheCurrentAftersaleWithoutRepeatingTheDecision(){
        String path=reviewPath();ReviewDecisionInput request=review("APPROVE",1,null);
        CheckoutOrderOperation completed=new CheckoutOrderOperation();completed.setRequestDigest(digest("1\nAPPROVE\nnull"));
        completed.setStatus("COMPLETED");completed.setResultJson("{\"status\":\"WAIT_RETURN\"}");
        when(checkoutMapper.lockOrderOperation(MERCHANT,path,KEY)).thenReturn(completed);
        AftersaleVO view=new AftersaleVO();view.setStatus("WAIT_RETURN");when(projection.merchantProjection(AFTER,SHOP,identity)).thenReturn(view);

        AftersaleVO result=service.review(identity,Long.toString(AFTER),request,KEY);

        assertEquals("WAIT_RETURN",result.getStatus());
        verify(aftersaleMapper,never()).lockMerchant(anyLong(),anyLong());
        verify(aftersaleMapper,never()).changeStatus(anyLong(),anyLong(),anyInt(),anyString(),anyString(),any(),any(),any());
        verifyNoInteractions(shopDetailClient);
    }

    @Test void returnInspectionMustCoverTheRequestedQuantityBeforeItCanAuthorizeMoney(){
        RootContext.bind("inspection-test-xid-1");
        ReturnInspectionInput request=new ReturnInspectionInput();request.setVersion(2);request.setReceived(true);request.setResellable(true);
        ReturnInspectionInput.Line line=new ReturnInspectionInput.Line();line.setOrderItemId("701");line.setQuantity(1);line.setResellableQuantity(1);request.setReceivedQuantities(List.of(line));request.setEvidenceFileIds(List.of());
        String path="/mall4cloud_order/m/aftersales/900/inspect";stubOperation(path,KEY,digest(new ObjectMapper().valueToTree(request).toString()));
        AftersaleEntity row=after("RETURNING","RETURN_REFUND");row.setVersion(2);
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(row);
        AftersaleItemEntity requested=new AftersaleItemEntity();requested.setAftersaleId(AFTER);requested.setOrderItemId(701L);requested.setQuantity(2);requested.setRefundGoodsFee(1000L);
        when(aftersaleMapper.listMerchantItems(List.of(AFTER),SHOP)).thenReturn(List.of(requested));

        ApiV1Exception error=assertThrows(ApiV1Exception.class,()->service.inspect(identity,Long.toString(AFTER),request,KEY));
        RootContext.unbind();

        assertEquals("REFUND_QUANTITY_EXCEEDED",error.getCode());
        verify(aftersaleMapper,never()).inspectReturn(anyLong(),anyLong(),anyInt(),anyBoolean(),anyBoolean(),anyString());
        verify(aftersaleMapper,never()).insertRefundAuthorization(any());
    }

    @Test void inspectionComparesLargeQuantitiesByValueAndAllResellableLinesStayResellable(){
        RootContext.bind("inspection-test-xid-2");
        ReturnInspectionInput request=new ReturnInspectionInput();request.setVersion(2);request.setReceived(true);request.setResellable(true);
        ReturnInspectionInput.Line line=new ReturnInspectionInput.Line();line.setOrderItemId("701");line.setQuantity(Integer.valueOf("1000"));line.setResellableQuantity(Integer.valueOf("1000"));
        request.setReceivedQuantities(List.of(line));request.setEvidenceFileIds(List.of());
        String path="/mall4cloud_order/m/aftersales/900/inspect";stubOperation(path,KEY,digest(new ObjectMapper().valueToTree(request).toString()));
        AftersaleEntity row=after("RETURNING","RETURN_REFUND");row.setVersion(2);
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(row);
        AftersaleItemEntity requested=new AftersaleItemEntity();requested.setOrderItemId(701L);requested.setQuantity(Integer.valueOf("1000"));
        when(aftersaleMapper.listMerchantItems(List.of(AFTER),SHOP)).thenReturn(List.of(requested));
        when(projection.claimInspectionEvidence(identity,AFTER,List.of())).thenReturn(List.of());
        // Reaching the inspection write proves quantity validation accepted equal, separately boxed values.
        when(aftersaleMapper.inspectReturn(eq(AFTER),eq(SHOP),eq(2),eq(true),eq(true),anyString())).thenReturn(0);

        ApiV1Exception error=assertThrows(ApiV1Exception.class,()->service.inspect(identity,Long.toString(AFTER),request,KEY));
        RootContext.unbind();

        assertEquals("VERSION_CONFLICT",error.getCode());
        verify(aftersaleMapper).inspectReturn(eq(AFTER),eq(SHOP),eq(2),eq(true),eq(true),anyString());
        var locks=inOrder(aftersaleMapper);
        locks.verify(aftersaleMapper).lockFulfillmentGuard(ORDER);
        locks.verify(aftersaleMapper).lockMerchant(AFTER,SHOP);
    }

    @Test void inspectionStoresClaimedFileIdsAndVerifiedMetadataBeforeAnyRefundSideEffect() throws Exception {
        RootContext.bind("inspection-test-xid-3");
        ReturnInspectionInput request=new ReturnInspectionInput();request.setVersion(2);request.setReceived(true);request.setResellable(true);
        ReturnInspectionInput.Line line=new ReturnInspectionInput.Line();line.setOrderItemId("701");line.setQuantity(1);line.setResellableQuantity(1);
        request.setReceivedQuantities(List.of(line));request.setEvidenceFileIds(List.of("9401"));
        String path="/mall4cloud_order/m/aftersales/900/inspect";stubOperation(path,KEY,digest(new ObjectMapper().valueToTree(request).toString()));
        AftersaleEntity row=after("RETURNING","RETURN_REFUND");row.setVersion(2);when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(row);
        AftersaleItemEntity requested=new AftersaleItemEntity();requested.setOrderItemId(701L);requested.setQuantity(1);
        when(aftersaleMapper.listMerchantItems(List.of(AFTER),SHOP)).thenReturn(List.of(requested));
        FileReferenceVO claimed=new FileReferenceVO();claimed.setFileId(9401L);claimed.setScene("AFTERSALE_INSPECTION");
        claimed.setStatus("READY");claimed.setScanState("CLEAN");claimed.setPrivateFile(true);claimed.setContextId("900");
        claimed.setContentType("image/jpeg");claimed.setSize(1234L);
        when(projection.claimInspectionEvidence(identity,AFTER,List.of("9401"))).thenReturn(List.of(claimed));
        when(aftersaleMapper.inspectReturn(eq(AFTER),eq(SHOP),eq(2),eq(true),eq(true),anyString())).thenReturn(0);

        ApiV1Exception error=assertThrows(ApiV1Exception.class,()->service.inspect(identity,Long.toString(AFTER),request,KEY));
        RootContext.unbind();

        assertEquals("VERSION_CONFLICT",error.getCode());
        ArgumentCaptor<String> json=ArgumentCaptor.forClass(String.class);
        verify(aftersaleMapper).inspectReturn(eq(AFTER),eq(SHOP),eq(2),eq(true),eq(true),json.capture());
        var inspection=new ObjectMapper().readTree(json.getValue());
        assertEquals("9401",inspection.path("evidenceFileIds").get(0).asText());
        assertEquals("image/jpeg",inspection.path("evidenceMetadata").get(0).path("contentType").asText());
        assertEquals(20L,inspection.path("operatorUserId").asLong());
        verify(aftersaleMapper,never()).insertRefundAuthorization(any());
        verify(aftersaleMapper,never()).insertRefundOutbox(any());
        verify(aftersaleMapper,never()).changeStatus(anyLong(),anyLong(),anyInt(),anyString(),anyString(),any(),any(),any());
    }

    @Test void completedInspectionReplayReadsCurrentProjectionWithoutClaimingAgain(){
        RootContext.bind("inspection-test-xid-4");
        ReturnInspectionInput request=new ReturnInspectionInput();request.setVersion(2);request.setReceived(true);request.setResellable(true);
        String path="/mall4cloud_order/m/aftersales/900/inspect";
        CheckoutOrderOperation saved=new CheckoutOrderOperation();saved.setRequestDigest(digest(new ObjectMapper().valueToTree(request).toString()));
        saved.setStatus("COMPLETED");saved.setResultJson("{}");
        when(checkoutMapper.lockOrderOperation(MERCHANT,path,KEY)).thenReturn(saved);
        AftersaleVO current=new AftersaleVO();current.setStatus("REFUNDING");
        when(projection.merchantProjection(AFTER,SHOP,identity)).thenReturn(current);

        AftersaleVO result=service.inspect(identity,Long.toString(AFTER),request,KEY);
        RootContext.unbind();

        assertEquals("REFUNDING",result.getStatus());
        verify(projection,never()).claimInspectionEvidence(any(),anyLong(),any());
        verify(aftersaleMapper,never()).inspectReturn(anyLong(),anyLong(),anyInt(),anyBoolean(),anyBoolean(),anyString());
        verify(aftersaleMapper,never()).insertRefundOutbox(any());
    }

    @Test void restockAuthorizationExposesOnlyTheCommittedSuccessfulRefundOutbox(){
        AftersaleRestockOutbox approved=new AftersaleRestockOutbox();approved.setBusinessId("aftersale:900:restock:701");
        approved.setAftersaleId(AFTER);approved.setOrderItemId(701L);approved.setShopId(SHOP);approved.setSkuId(7001L);approved.setQuantity(3);
        when(aftersaleMapper.getApprovedRestock(approved.getBusinessId())).thenReturn(approved);

        var result=service.restockAuthorization(approved.getBusinessId());

        assertEquals("APPROVED",result.status());assertEquals(3,result.quantity());assertEquals(7001L,result.skuId());assertEquals(SHOP,result.shopId());
        ApiV1Exception missing=assertThrows(ApiV1Exception.class,()->service.restockAuthorization("aftersale:900:restock:702"));
        assertEquals("NOT_FOUND",missing.getCode());
    }

    @Test void paymentSuccessIsAcceptedOnlyWhenItMatchesTheImmutableAuthorizationAndReplayIsHarmless(){
        AftersaleRefundAuthorization auth=authorization();
        when(aftersaleMapper.getRefundAuthorization("aftersale:900","auth-900")).thenReturn(auth);
        RefundResultEventDTO wrong=new RefundResultEventDTO("ev-wrong","auth-900","aftersale:900","rf-900","SUCCEEDED",999L,"CNY","TEST","provider-900",1L,NOW,null);
        ApiV1Exception mismatch=assertThrows(ApiV1Exception.class,()->service.receiveRefundResult(wrong));
        assertEquals("AFTERSALE_STATE_CONFLICT",mismatch.getCode());
        verify(aftersaleMapper,never()).insertRefundResultEvent(any());

        RefundResultEventDTO good=new RefundResultEventDTO("ev-good","auth-900","aftersale:900","rf-900","SUCCEEDED",1000L,"CNY","TEST","provider-900",1L,NOW,null);
        AftersaleEntity inProgress=after("REFUNDING","REFUND_ONLY");inProgress.setRefundAuthorizationId("auth-900");
        AftersaleEntity completed=after("COMPLETED","REFUND_ONLY");completed.setRefundAuthorizationId("auth-900");completed.setRefundId("rf-900");
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(inProgress,completed);
        when(aftersaleMapper.insertRefundResultEvent(any())).thenReturn(1,0);
        when(aftersaleMapper.countHeldRefundLedger(AFTER)).thenReturn(1);
        when(aftersaleMapper.updateRefundOutcome(AFTER,"auth-900","COMPLETED","rf-900")).thenReturn(1);
        when(orderMapper.selectOrder(ORDER,SHOP)).thenReturn(order(OrderStatusValue.SHIPPED));
        when(aftersaleMapper.insertEvent(any(AftersaleEventEntity.class))).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(100L);return 1;});
        when(aftersaleMapper.updateRefundOutbox("auth-900","SENT",null)).thenReturn(1);
        when(aftersaleMapper.getRefundResultEvent("ev-good")).thenReturn(null,resultEvent("ev-good","auth-900","rf-900",1000L));

        assertTrue(service.receiveRefundResult(good));
        assertTrue(service.receiveRefundResult(good));
        var locks=inOrder(aftersaleMapper);
        locks.verify(aftersaleMapper).lockFulfillmentGuard(ORDER);
        locks.verify(aftersaleMapper).lockMerchant(AFTER,SHOP);
        verify(aftersaleMapper,times(1)).updateRefundOutcome(AFTER,"auth-900","COMPLETED","rf-900");
        verify(aftersaleMapper,times(1)).setRefundLedgerOutcome(AFTER,"SUCCEEDED");
        verify(marketingRefundOutbox,times(1)).enqueue(auth,"rf-900");
    }

    @Test void durableRefundReferenceDoesNotConfirmMoneyOrReleaseReservations(){
        when(aftersaleMapper.getRefundAuthorization("aftersale:900","auth-900")).thenReturn(authorization());
        when(aftersaleMapper.findFulfillmentGuard(ORDER)).thenReturn(ORDER);
        var pending=after("REFUNDING","REFUND_ONLY");pending.setRefundAuthorizationId("auth-900");
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(pending);
        when(aftersaleMapper.updateRefundOutcome(AFTER,"auth-900","REFUNDING","1001")).thenReturn(1);
        service.recordRefundReference("aftersale:900","auth-900","1001");
        verify(aftersaleMapper).updateRefundOutcome(AFTER,"auth-900","REFUNDING","1001");
        verify(aftersaleMapper,never()).insertFulfillmentGuard(ORDER);
        verify(aftersaleMapper,never()).setRefundLedgerOutcome(anyLong(),anyString());
        verify(aftersaleMapper,never()).insertRestockOutbox(anyList());
    }

    @Test void existingRefundReferenceIsIdempotentAndCannotBeReplaced(){
        when(aftersaleMapper.getRefundAuthorization("aftersale:900","auth-900")).thenReturn(authorization());
        var pending=after("REFUNDING","REFUND_ONLY");pending.setRefundAuthorizationId("auth-900");pending.setRefundId("1001");
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(pending);
        service.recordRefundReference("aftersale:900","auth-900","1001");
        assertEquals("AFTERSALE_STATE_CONFLICT",assertThrows(ApiV1Exception.class,
                ()->service.recordRefundReference("aftersale:900","auth-900","1002")).getCode());
        verify(aftersaleMapper,never()).updateRefundOutcome(anyLong(),anyString(),anyString(),anyString());
    }

    @Test void resultCannotReplaceAnAlreadyPublishedRefundReference(){
        when(aftersaleMapper.getRefundAuthorization("aftersale:900","auth-900")).thenReturn(authorization());
        var pending=after("REFUNDING","REFUND_ONLY");pending.setRefundAuthorizationId("auth-900");pending.setRefundId("1001");
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(pending);
        var event=new RefundResultEventDTO("ev-other","auth-900","aftersale:900","1002","SUCCEEDED",1000L,"CNY","TEST",null,1L,NOW,null);
        assertEquals("AFTERSALE_STATE_CONFLICT",assertThrows(ApiV1Exception.class,()->service.receiveRefundResult(event)).getCode());
        verify(aftersaleMapper,never()).insertRefundResultEvent(any());
        verify(aftersaleMapper,never()).setRefundLedgerOutcome(anyLong(),anyString());
    }

    @Test void unknownRefundOutcomeKeepsTheReservationAndDoesNotRestock(){
        AftersaleRefundAuthorization auth=authorization();
        when(aftersaleMapper.getRefundAuthorization("aftersale:900","auth-900")).thenReturn(auth);
        RefundResultEventDTO unknown=new RefundResultEventDTO("ev-unknown","auth-900","aftersale:900","rf-900","UNKNOWN",1000L,"CNY","TEST","provider-900",2L,NOW,"结果待核验");
        AftersaleEntity inProgress=after("REFUNDING","REFUND_ONLY");inProgress.setRefundAuthorizationId("auth-900");
        when(aftersaleMapper.insertRefundResultEvent(any())).thenReturn(1);
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(inProgress);
        when(aftersaleMapper.countHeldRefundLedger(AFTER)).thenReturn(1);
        when(aftersaleMapper.updateRefundOutcome(AFTER,"auth-900","REFUNDING","rf-900")).thenReturn(1);
        when(aftersaleMapper.insertEvent(any(AftersaleEventEntity.class))).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(100L);return 1;});
        when(aftersaleMapper.updateRefundOutbox("auth-900","SENT",null)).thenReturn(1);

        assertTrue(service.receiveRefundResult(unknown));

        verify(aftersaleMapper).setRefundLedgerOutcome(AFTER,"UNKNOWN");
        verify(aftersaleMapper,never()).insertRestockOutbox(anyList());
        verify(aftersaleMapper,never()).updateRefundOutcome(AFTER,"auth-900","COMPLETED","rf-900");
    }

    @Test void olderRefundEventIsAcknowledgedWithoutRollingBackANewerSuccess(){
        AftersaleRefundAuthorization auth=authorization();
        when(aftersaleMapper.getRefundAuthorization("aftersale:900","auth-900")).thenReturn(auth);
        AftersaleEntity completed=after("COMPLETED","REFUND_ONLY");completed.setRefundAuthorizationId("auth-900");completed.setRefundId("rf-900");
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(completed);
        AftersaleRefundResultEvent latest=resultEvent("ev-success-v3","auth-900","rf-900",1000L);
        latest.setEventVersion(3L);latest.setOccurredAt(Date.from(NOW.plusSeconds(3)));
        when(aftersaleMapper.getLatestRefundResultEvent("auth-900")).thenReturn(latest);
        when(aftersaleMapper.insertRefundResultEvent(any())).thenReturn(1);
        RefundResultEventDTO stale=new RefundResultEventDTO("ev-failed-v2","auth-900","aftersale:900","rf-900","FAILED",1000L,"CNY","TEST","provider-900",2L,NOW.plusSeconds(2),"旧失败结果");

        assertTrue(service.receiveRefundResult(stale));

        verify(aftersaleMapper).insertRefundResultEvent(argThat(event->Objects.equals(event.getEventVersion(),2L)&&"FAILED".equals(event.getStatus())));
        verify(aftersaleMapper,never()).setRefundLedgerOutcome(anyLong(),anyString());
        verify(aftersaleMapper,never()).updateRefundOutcome(anyLong(),anyString(),anyString(),anyString());
    }

    @Test void returnedRefundRestocksOnlyTheInspectedResellableQuantityAfterTrustedSuccess(){
        AftersaleRefundAuthorization auth=authorization();
        when(aftersaleMapper.getRefundAuthorization("aftersale:900","auth-900")).thenReturn(auth);
        RefundResultEventDTO good=new RefundResultEventDTO("ev-return-success","auth-900","aftersale:900","rf-900","SUCCEEDED",1000L,"CNY","TEST","provider-900",3L,NOW,null);
        AftersaleEntity inProgress=after("REFUNDING","RETURN_REFUND");inProgress.setRefundAuthorizationId("auth-900");
        when(aftersaleMapper.insertRefundResultEvent(any())).thenReturn(1);
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(inProgress);
        when(aftersaleMapper.countHeldRefundLedger(AFTER)).thenReturn(2);
        when(aftersaleMapper.updateRefundOutcome(AFTER,"auth-900","COMPLETED","rf-900")).thenReturn(1);
        when(orderMapper.selectOrder(ORDER,SHOP)).thenReturn(order(5));
        OrderItem resellable=new OrderItem();resellable.setOrderItemId(701L);resellable.setSkuId(7001L);
        OrderItem damaged=new OrderItem();damaged.setOrderItemId(702L);damaged.setSkuId(7002L);
        when(consumerOrderMapper.selectOwnedOrderItems(List.of(ORDER),CONSUMER)).thenReturn(List.of(resellable,damaged));
        AftersaleItemEntity first=new AftersaleItemEntity();first.setOrderItemId(701L);first.setQuantity(1);
        AftersaleItemEntity second=new AftersaleItemEntity();second.setOrderItemId(702L);second.setQuantity(1);
        when(aftersaleMapper.listMerchantItems(List.of(AFTER),SHOP)).thenReturn(List.of(first,second));
        AftersaleReturnEntity inspection=new AftersaleReturnEntity();inspection.setInspectionJson("{\"receivedQuantities\":[{\"orderItemId\":\"701\",\"quantity\":1,\"resellableQuantity\":1},{\"orderItemId\":\"702\",\"quantity\":1,\"resellableQuantity\":0}]}");
        when(aftersaleMapper.getReturnInfo(AFTER)).thenReturn(inspection);
        when(aftersaleMapper.insertRestockOutbox(anyList())).thenReturn(1);
        when(aftersaleMapper.insertEvent(any(AftersaleEventEntity.class))).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(100L);return 1;});
        when(aftersaleMapper.updateRefundOutbox("auth-900","SENT",null)).thenReturn(1);

        assertTrue(service.receiveRefundResult(good));

        ArgumentCaptor<List> outbox=ArgumentCaptor.forClass(List.class);
        verify(aftersaleMapper).insertRestockOutbox(outbox.capture());
        assertEquals(1,outbox.getValue().size());
        AftersaleRestockOutbox restock=(AftersaleRestockOutbox)outbox.getValue().get(0);
        assertEquals("aftersale:900:restock:701",restock.getBusinessId());
        assertEquals(1,restock.getQuantity());
        assertEquals(7001L,restock.getSkuId());
    }

    @Test void zeroCashSettlesRightsOnceWithoutFabricatingProviderEvents(){
        var auth=authorization();auth.setAmountFee(0L);auth.setRefundGoodsFee(0L);auth.setRefundFreightFee(0L);auth.setPaymentGroupId("group-zero");auth.setPaymentAttemptId("zero-settlement");
        when(aftersaleMapper.getRefundAuthorization("aftersale:900","auth-900")).thenReturn(auth);
        var pending=after("REFUNDING","REFUND_ONLY");pending.setRefundAuthorizationId("auth-900");pending.setRefundGoodsFee(0L);var completed=after("COMPLETED","REFUND_ONLY");completed.setRefundAuthorizationId("auth-900");completed.setRefundId("zero-auth-900");
        when(aftersaleMapper.lockMerchant(AFTER,SHOP)).thenReturn(pending,completed);
        var group=new CheckoutPaymentGroupVO();group.setStatus("PAID");group.setPaymentGroupId("group-zero");group.setSettlementAttemptId("zero-settlement");when(checkoutMapper.getPaymentGroupByOrder(ORDER,CONSUMER)).thenReturn(group);
        var allocation=new com.mall4j.cloud.order.model.OrderItemSettlementSnapshot();allocation.setOrderItemId(701L);allocation.setPaidGoodsFee(0L);when(checkoutMapper.getOrderItemSettlementSnapshots(ORDER,CONSUMER)).thenReturn(List.of(allocation));
        var item=new AftersaleItemEntity();item.setOrderItemId(701L);item.setQuantity(1);item.setRefundGoodsFee(0L);when(aftersaleMapper.listMerchantItems(List.of(AFTER),SHOP)).thenReturn(List.of(item));
        when(aftersaleMapper.updateRefundOutcome(AFTER,"auth-900","COMPLETED","zero-auth-900")).thenReturn(1);when(aftersaleMapper.countHeldRefundLedger(AFTER)).thenReturn(1);when(orderMapper.selectOrder(ORDER,SHOP)).thenReturn(order(3));
        when(aftersaleMapper.insertEvent(any(AftersaleEventEntity.class))).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(100L);return 1;});
        var rights=mock(MarketingRefundOutboxService.class);org.springframework.test.util.ReflectionTestUtils.setField(service,"marketingRefundOutbox",rights);
        assertTrue(service.settleZeroRefund("aftersale:900","auth-900"));assertTrue(service.settleZeroRefund("aftersale:900","auth-900"));
        verify(rights,times(1)).enqueue(auth,"zero-auth-900");verify(aftersaleMapper,times(1)).setRefundLedgerOutcome(AFTER,"SUCCEEDED");verify(aftersaleMapper,never()).insertRefundResultEvent(any());
    }

    private AftersaleEntity after(String status,String type){AftersaleEntity a=new AftersaleEntity();a.setAftersaleId(AFTER);a.setOrderId(ORDER);a.setUserId(CONSUMER);a.setShopId(SHOP);a.setStatus(status);a.setType(type);a.setVersion(1);a.setRefundGoodsFee(1000L);a.setRefundFreightFee(0L);return a;}
    private AftersaleRefundAuthorization authorization(){AftersaleRefundAuthorization a=new AftersaleRefundAuthorization();a.setAuthorizationId("auth-900");a.setBusinessKey("aftersale:900");a.setAftersaleId(AFTER);a.setOrderId(ORDER);a.setUserId(CONSUMER);a.setShopId(SHOP);a.setAmountFee(1000L);a.setCurrency("CNY");return a;}
    private Order order(int status){Order o=new Order();o.setOrderId(ORDER);o.setUserId(CONSUMER);o.setShopId(SHOP);o.setStatus(status);o.setIsPayed(1);o.setVersion(4L);return o;}
    private AftersaleRefundResultEvent resultEvent(String id,String auth,String refund,long amount){AftersaleRefundResultEvent e=new AftersaleRefundResultEvent();e.setEventId(id);e.setAuthorizationId(auth);e.setRefundId(refund);e.setStatus("SUCCEEDED");e.setEventVersion(1L);e.setAmountFee(amount);e.setCurrency("CNY");e.setOccurredAt(Date.from(NOW));return e;}
    private ReviewDecisionInput review(String decision,int version,String reason){ReviewDecisionInput r=new ReviewDecisionInput();r.setDecision(decision);r.setVersion(version);r.setReason(reason);return r;}
    private String reviewPath(){return "/mall4cloud_order/m/aftersales/900/review";}
    private void stubOperation(String path,String key,String hash){CheckoutOrderOperation op=new CheckoutOrderOperation();op.setRequestDigest(hash);op.setStatus("PROCESSING");when(checkoutMapper.lockOrderOperation(MERCHANT,path,key)).thenReturn(op);}
    private String digest(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    private static final class OrderStatusValue {static final int SHIPPED=3;}
}
