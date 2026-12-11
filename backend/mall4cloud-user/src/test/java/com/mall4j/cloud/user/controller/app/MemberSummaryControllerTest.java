package com.mall4j.cloud.user.controller.app;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.user.feign.*;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.user.service.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

class MemberSummaryControllerTest {
    private final ConsumerSettingsService settings=mock(ConsumerSettingsService.class);
    private final PointsLedgerService points=mock(PointsLedgerService.class);
    private final ConsumerMessageService messages=mock(ConsumerMessageService.class);
    private final OrderMemberSummaryFeignClient orders=mock(OrderMemberSummaryFeignClient.class);
    private final CouponMemberSummaryFeignClient coupons=mock(CouponMemberSummaryFeignClient.class);
    private final ProductMemberSummaryFeignClient products=mock(ProductMemberSummaryFeignClient.class);
    private final BalanceMemberSummaryFeignClient balances=mock(BalanceMemberSummaryFeignClient.class);
    private final MemberSummaryController controller=new MemberSummaryController(settings,points,messages,orders,coupons,products,balances);
    @BeforeEach void setup(){
        var user=new UserInfoInTokenBO();user.setUserId(1L);user.setSysType(0);AuthUserContext.set(user);
        when(settings.profile()).thenReturn(new ConsumerSettingsService.Profile("1","Fixture","19900000001","UNDISCLOSED",null,"",null,"Basic",1));
        when(points.account(1)).thenReturn(Map.of("availablePoints",3L));when(messages.unreadCount()).thenReturn(Map.of("unreadCount",2L));
        when(coupons.summary(1)).thenReturn(ServerResponseEntity.success(Map.of("availableCouponCount",4L)));
        when(balances.summary(1)).thenReturn(ServerResponseEntity.success(Map.of("balanceFee",800L)));
        when(products.summary(1)).thenReturn(ServerResponseEntity.success(Map.of("favoriteCount",5L)));
        when(orders.summary(1)).thenReturn(ServerResponseEntity.success(Map.of("pendingPayment",1L,"pendingShipment",2L,"pendingReceipt",3L,"pendingReview",4L,"aftersales",5L)));
    }
    @AfterEach void clean(){AuthUserContext.clean();}
    private void unavailable(){assertEquals("SERVICE_UNAVAILABLE",assertThrows(ApiV1Exception.class,controller::summary).getCode());}
    @Test void combinesOriginalOwnerFactsWithoutFallbackValues(){
        var result=controller.summary().getData();assertEquals(800L,result.get("balanceFee"));assertEquals(4L,result.get("availableCouponCount"));assertEquals(5L,result.get("favoriteCount"));
        verify(coupons).summary(1);verify(balances).summary(1);verify(products).summary(1);verify(orders).summary(1);
    }
    @Test void missingRequiredFactsBecomeDependencyErrorsRatherThanNullOrZero(){
        when(coupons.summary(1)).thenReturn(ServerResponseEntity.success(Map.of()));unavailable();
        when(coupons.summary(1)).thenReturn(ServerResponseEntity.success(Map.of("availableCouponCount",4L)));
        when(balances.summary(1)).thenReturn(ServerResponseEntity.success(Map.of()));unavailable();
        when(balances.summary(1)).thenReturn(ServerResponseEntity.success(Map.of("balanceFee",800L)));
        when(products.summary(1)).thenReturn(ServerResponseEntity.success(Map.of()));unavailable();
        when(products.summary(1)).thenReturn(ServerResponseEntity.success(Map.of("favoriteCount",5L)));
        when(orders.summary(1)).thenReturn(ServerResponseEntity.success(Map.of("pendingPayment",1L)));unavailable();
    }
    @Test void upstreamTransportAndInvalidCountsRemainExplicitlyUnavailable(){
        when(coupons.summary(anyLong())).thenThrow(new IllegalStateException("source unavailable"));unavailable();
        doReturn(ServerResponseEntity.success(Map.of("availableCouponCount",-1L))).when(coupons).summary(1);unavailable();
        when(coupons.summary(1)).thenReturn(ServerResponseEntity.success(Map.of("availableCouponCount",Long.MAX_VALUE)));unavailable();
    }
}
