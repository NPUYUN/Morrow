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
 @GetMapping("/a/member/summary") public ServerResponseEntity<Map<String,Object>> summary(){long user=BusinessAccess.consumer();return ServerResponseEntity.success(Map.of("profile",settings.profile(),"points",points.account(user),"availableCouponCount",facts(coupons.summary(user)).get("availableCouponCount"),"balanceFee",facts(balances.summary(user)).get("balanceFee"),"orderCounts",facts(orders.summary(user)),"unreadMessages",messages.unreadCount().get("unreadCount"),"favoriteCount",facts(products.summary(user)).get("favoriteCount")));}
 private Map<String,Long> facts(ServerResponseEntity<Map<String,Long>> response){if(response==null || !response.isSuccess() || response.getData()==null || response.getData().values().stream().anyMatch(v->v==null || v<0))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");return response.getData();}
}
