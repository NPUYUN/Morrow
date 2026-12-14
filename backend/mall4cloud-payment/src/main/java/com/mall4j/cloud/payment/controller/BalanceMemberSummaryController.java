package com.mall4j.cloud.payment.controller;
import com.mall4j.cloud.api.user.feign.BalanceMemberSummaryFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.Map;
@RestController public class BalanceMemberSummaryController implements BalanceMemberSummaryFeignClient {
 private final com.mall4j.cloud.payment.service.checkout.BalanceService balances;public BalanceMemberSummaryController(com.mall4j.cloud.payment.service.checkout.BalanceService balances){this.balances=balances;}
 @Override public ServerResponseEntity<Map<String,Long>> summary(long userId){if(userId<=0)throw ApiV1Exception.rejected("VALIDATION_FAILED");return ServerResponseEntity.success(Map.of("balanceFee",((Number)balances.account(userId).get("balanceFee")).longValue()));}
}
