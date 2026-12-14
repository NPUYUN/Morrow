package com.mall4j.cloud.user.controller.app;
import com.mall4j.cloud.api.user.feign.*;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.user.service.*;
import org.springframework.web.bind.annotation.*;
import java.util.*;
@RestController public class MemberSummaryController {
 private final ConsumerSettingsService settings;private final PointsLedgerService points;private final ConsumerMessageService messages;
 private final OrderMemberSummaryFeignClient orders;private final CouponMemberSummaryFeignClient coupons;private final ProductMemberSummaryFeignClient products;private final BalanceMemberSummaryFeignClient balances;
 public MemberSummaryController(ConsumerSettingsService settings,PointsLedgerService points,ConsumerMessageService messages,OrderMemberSummaryFeignClient orders,CouponMemberSummaryFeignClient coupons,ProductMemberSummaryFeignClient products,BalanceMemberSummaryFeignClient balances){this.settings=settings;this.points=points;this.messages=messages;this.orders=orders;this.coupons=coupons;this.products=products;this.balances=balances;}
 @GetMapping("/a/member/summary") public ServerResponseEntity<Map<String,Object>> summary(){long user=BusinessAccess.consumer();return ServerResponseEntity.success(Map.of("profile",settings.profile(),"points",points.account(user),"availableCouponCount",facts(()->coupons.summary(user),"availableCouponCount").get("availableCouponCount"),"balanceFee",facts(()->balances.summary(user),"balanceFee").get("balanceFee"),"orderCounts",facts(()->orders.summary(user),"pendingPayment","pendingShipment","pendingReceipt","pendingReview","aftersales"),"unreadMessages",messages.unreadCount().get("unreadCount"),"favoriteCount",facts(()->products.summary(user),"favoriteCount").get("favoriteCount")));}
 private Map<String,Long> facts(java.util.function.Supplier<ServerResponseEntity<Map<String,Long>>> call,String... required){
  try{var response=call.get();
   if(response==null || !response.isSuccess() || response.getData()==null || !response.getData().keySet().containsAll(Arrays.asList(required))
     || response.getData().values().stream().anyMatch(v->v==null || v<0 || v>9_007_199_254_740_991L))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");return response.getData();
  }catch(ApiV1Exception failure){throw failure;}catch(RuntimeException failure){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
 }
}
