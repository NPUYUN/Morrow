package com.mall4j.cloud.multishop.controller;
import com.mall4j.cloud.api.user.feign.CouponMemberSummaryFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.Map;
@RestController public class CouponMemberSummaryController implements CouponMemberSummaryFeignClient {
 private final com.mall4j.cloud.multishop.service.MarketingCouponService coupons;public CouponMemberSummaryController(com.mall4j.cloud.multishop.service.MarketingCouponService coupons){this.coupons=coupons;}
 @Override public ServerResponseEntity<Map<String,Long>> summary(long userId){if(userId<=0)throw ApiV1Exception.rejected("VALIDATION_FAILED");return ServerResponseEntity.success(Map.of("availableCouponCount",((Number)coupons.mine(userId,1,1,"AVAILABLE").get("total")).longValue()));}
}
