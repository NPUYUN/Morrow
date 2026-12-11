package com.mall4j.cloud.product.controller;
import com.mall4j.cloud.api.product.feign.WorkbenchProductFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.RestController;
import java.util.*;
@RestController public class WorkbenchProductController implements WorkbenchProductFeignClient {
 private final JdbcTemplate jdbc;public WorkbenchProductController(JdbcTemplate jdbc){this.jdbc=jdbc;}
 @Override public ServerResponseEntity<Map<String,Long>> facts(long shop){if(shop<0)throw ApiV1Exception.rejected("VALIDATION_FAILED");long products=shop==0?jdbc.queryForObject("SELECT COUNT(*) FROM spu WHERE status<>-1 AND review_status='PENDING'",Long.class):jdbc.queryForObject("SELECT COUNT(*) FROM spu WHERE shop_id=? AND status=0 AND review_status='APPROVED'",Long.class,shop);long reviews=shop==0?jdbc.queryForObject("SELECT COUNT(*) FROM consumer_review WHERE status='PENDING'",Long.class):jdbc.queryForObject("SELECT COUNT(*) FROM consumer_review WHERE shop_id=? AND status='APPROVED' AND (merchant_reply IS NULL OR merchant_reply='')",Long.class,shop);return ServerResponseEntity.success(Map.of("pendingProducts",products,"unrepliedReviews",reviews));}
}
