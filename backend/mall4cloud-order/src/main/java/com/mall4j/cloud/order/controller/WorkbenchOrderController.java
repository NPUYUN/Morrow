package com.mall4j.cloud.order.controller;
import com.mall4j.cloud.api.order.feign.WorkbenchOrderFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.order.service.MerchantOrderQueryService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.RestController;
import java.util.*;
@RestController public class WorkbenchOrderController implements WorkbenchOrderFeignClient {
 private final JdbcTemplate jdbc;private final MerchantOrderQueryService orders;public WorkbenchOrderController(JdbcTemplate jdbc,MerchantOrderQueryService orders){this.jdbc=jdbc;this.orders=orders;}
 @Override public ServerResponseEntity<Map<String,Object>> facts(long shop){if(shop<0)throw ApiV1Exception.rejected("VALIDATION_FAILED");if(shop==0)return ServerResponseEntity.success(Map.of("pendingOrders",jdbc.queryForObject("SELECT COUNT(*) FROM `order` WHERE delete_status=0 AND status=2",Long.class),"pendingAftersales",jdbc.queryForObject("SELECT COUNT(*) FROM order_aftersale WHERE status='PLATFORM_PENDING'",Long.class),"recentOrders",List.of(),"recentOrdersUnavailableReason","平台工作台不提供跨店订单明细"));
  long pending=jdbc.queryForObject("SELECT COUNT(*) FROM `order` WHERE shop_id=? AND delete_status=0 AND status=2",Long.class,shop),after=jdbc.queryForObject("SELECT COUNT(*) FROM order_aftersale WHERE shop_id=? AND status IN ('PENDING_REVIEW','RETURNING','WAIT_INSPECTION')",Long.class,shop);
  var ids=jdbc.queryForList("SELECT order_id FROM `order` WHERE shop_id=? AND delete_status IN (0,2) ORDER BY create_time DESC,order_id DESC LIMIT 5",Long.class,shop);
  return ServerResponseEntity.success(Map.of("pendingOrders",pending,"pendingAftersales",after,"recentOrders",ids.stream().map(order->orders.summaryForWorkbench(shop,order)).toList()));
 }
}
