package com.mall4j.cloud.product.controller;
import com.mall4j.cloud.api.user.feign.ProductMemberSummaryFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.Map;
@RestController public class ProductMemberSummaryController implements ProductMemberSummaryFeignClient {
 private final JdbcTemplate jdbc; public ProductMemberSummaryController(JdbcTemplate jdbc){this.jdbc=jdbc;}
 @Override public ServerResponseEntity<Map<String,Long>> summary(long userId){if(userId<=0)throw ApiV1Exception.rejected("VALIDATION_FAILED");return ServerResponseEntity.success(Map.of("favoriteCount",jdbc.queryForObject("SELECT COUNT(*) FROM consumer_product_favorite WHERE user_id=?",Long.class,userId)));}
}
