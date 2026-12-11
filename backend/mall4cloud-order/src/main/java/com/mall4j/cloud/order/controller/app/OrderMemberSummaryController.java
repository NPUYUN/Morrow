package com.mall4j.cloud.order.controller.app;
import com.mall4j.cloud.api.user.feign.OrderMemberSummaryFeignClient;
import com.mall4j.cloud.api.product.feign.ConsumerReviewFeignClient;
import com.mall4j.cloud.api.product.dto.ReviewEligibilityQueryDTO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
@RestController public class OrderMemberSummaryController implements OrderMemberSummaryFeignClient {
 private final JdbcTemplate jdbc;private final ConsumerReviewFeignClient reviews;
 public OrderMemberSummaryController(JdbcTemplate jdbc,ConsumerReviewFeignClient reviews){this.jdbc=jdbc;this.reviews=reviews;}
 @Override public ServerResponseEntity<Map<String,Long>> summary(long userId){
  if(userId<=0)throw ApiV1Exception.rejected("VALIDATION_FAILED");Map<String,Long> out=new LinkedHashMap<>();
  for(var entry:Map.of("pendingPayment",1,"pendingShipment",2,"pendingReceipt",3).entrySet())out.put(entry.getKey(),jdbc.queryForObject("SELECT COUNT(*) FROM `order` WHERE user_id=? AND delete_status=0 AND status=?",Long.class,userId,entry.getValue()));
  out.put("aftersales",jdbc.queryForObject("SELECT COUNT(*) FROM order_aftersale WHERE user_id=? AND status NOT IN ('COMPLETED','CLOSED','REJECTED')",Long.class,userId));
  var items=jdbc.queryForList("SELECT i.order_item_id,i.order_id FROM order_item i JOIN `order` o ON o.order_id=i.order_id WHERE o.user_id=? AND i.user_id=? AND o.delete_status=0 AND o.status=5",userId,userId);
  Map<String,Long> orders=new HashMap<>();for(var item:items)orders.put(item.get("order_item_id").toString(),((Number)item.get("order_id")).longValue());Set<Long> pending=new HashSet<>();var ids=new ArrayList<>(orders.keySet());
  for(int start=0;start<ids.size();start+=100){var input=new ReviewEligibilityQueryDTO();input.setUserId(Long.toString(userId));var batch=ids.subList(start,Math.min(start+100,ids.size()));input.setOrderItemIds(batch);var response=reviews.getOrderItemReviewEligibility(input);if(response==null || !response.isSuccess() || response.getData()==null || response.getData().size()!=batch.size())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");for(var fact:response.getData()){if(!orders.containsKey(fact.getOrderItemId()))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");if(fact.isReviewable())pending.add(orders.get(fact.getOrderItemId()));}}
  out.put("pendingReview",(long)pending.size());return ServerResponseEntity.success(out);
 }
}
