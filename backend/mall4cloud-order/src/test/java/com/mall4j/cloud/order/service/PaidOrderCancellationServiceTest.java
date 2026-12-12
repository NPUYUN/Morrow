package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.order.dto.app.*;
import com.mall4j.cloud.order.mapper.*;
import com.mall4j.cloud.order.model.*;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.vo.app.*;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PaidOrderCancellationServiceTest {
    final CheckoutMapper checkout=mock(CheckoutMapper.class);
    final ConsumerOrderQueryMapper orders=mock(ConsumerOrderQueryMapper.class);
    final AftersaleMapper refunds=mock(AftersaleMapper.class);
    final ConsumerAftersaleService aftersales=mock(ConsumerAftersaleService.class);
    final MerchantAftersaleService approval=mock(MerchantAftersaleService.class);
    final PaidOrderCancellationService service=new PaidOrderCancellationService(checkout,orders,refunds,aftersales,approval,new ObjectMapper());
    final String key="paid-cancel-fixture-001";
    final CheckoutOrderOperation op=new CheckoutOrderOperation();
    final Order order=new Order();
    final CancelOrderRequest input=new CancelOrderRequest();
    @BeforeEach void setup() {
        var identity=new UserInfoInTokenBO();identity.setUserId(3L);identity.setSysType(0);AuthUserContext.set(identity);
        input.setVersion(4);input.setReason("取消未发货订单");order.setOrderId(2L);order.setUserId(3L);order.setVersion(4L);order.setStatus(2);order.setIsPayed(1);
        when(checkout.insertOrderOperationIgnore(any())).thenAnswer(call->{if(op.getRequestDigest()==null)op.setRequestDigest(call.<CheckoutOrderOperation>getArgument(0).getRequestDigest());return 1;});
        when(checkout.lockOrderOperation(anyLong(),anyString(),anyString())).thenReturn(op);
        when(refunds.lockFulfillmentGuard(2L)).thenReturn(2L);
        when(orders.selectOwnedOrderForUpdate(2L,3L)).thenReturn(order);when(orders.selectOwnedOrder(2L,3L)).thenReturn(order);
        var group=new CheckoutPaymentGroupVO();group.setPaymentGroupId("paid-group");when(checkout.getPaymentGroupByOrder(2L,3L)).thenReturn(group);
        var after=new AftersaleVO();after.setAftersaleId("9");after.setStatus("REFUNDING");
        when(aftersales.apply(eq(identity),any(),anyString())).thenReturn(after);when(aftersales.detail(identity,"9")).thenReturn(after);
    }
    @AfterEach void clear() { AuthUserContext.clean(); }
    @Test void derivesAllQuantitiesAndRefundAmountsFromOwnedEligibilityBeforeApproval() {
        var item=new OrderItem();item.setOrderItemId(11L);item.setCount(2);
        when(orders.selectOwnedOrderItems(List.of(2L),3L)).thenReturn(List.of(item));
        var eligibility=new AftersaleEligibilityVO();eligibility.setItems(List.of(new AftersaleEligibilityVO.Item("11","22","fixture",null,16200L,2,List.of("REFUND_ONLY"),false,List.of(),null)));
        when(aftersales.eligibility(any(),eq("2"))).thenReturn(eligibility);
        when(checkout.completeOrderOperation(anyLong(),anyString(),anyString(),anyString())).thenReturn(1);
        assertEquals("PROCESSING",service.cancel(2,input,key).operationState());
        var request=ArgumentCaptor.forClass(AftersaleApplyRequest.class);verify(aftersales).apply(any(),request.capture(),anyString());
        assertEquals(16200L,request.getValue().getItems().get(0).getRefundGoodsFee());assertEquals(2,request.getValue().getItems().get(0).getQuantity());
        assertEquals(0L,request.getValue().getRefundFreightFee());verify(approval).approveUnshippedCancellation(9L,3L);
    }
    @Test void originalKeyRestoresCurrentRefundBeforeCheckingAdvancedOrderVersion() {
        op.setStatus("COMPLETED");op.setResultJson("{\"aftersaleId\":\"9\"}");order.setVersion(5L);order.setStatus(6);
        assertEquals(6,service.cancel(2,input,key).status());verify(refunds,never()).insertFulfillmentGuard(anyLong());verifyNoInteractions(approval);
    }
    @Test void changedRequestCannotReuseTheOriginalKey() {
        op.setRequestDigest("another-body");assertThrows(ApiV1Exception.class,()->service.cancel(2,input,key));verifyNoInteractions(orders,approval);
    }
    @Test void staleVersionCannotOpenARefundOrApprove() {
        order.setVersion(5L);assertThrows(ApiV1Exception.class,()->service.cancel(2,input,key));verifyNoInteractions(aftersales,approval);
    }
}
