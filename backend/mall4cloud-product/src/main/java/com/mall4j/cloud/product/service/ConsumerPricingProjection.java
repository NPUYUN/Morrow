package com.mall4j.cloud.product.service;

import com.mall4j.cloud.api.product.dto.CommercialPriceRequest;
import com.mall4j.cloud.api.product.vo.CommercialPrice;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

/** Request-scoped projection; personalized prices must never enter the shared SPU/ES cache. */
@Service
public class ConsumerPricingProjection {
 private final JdbcTemplate jdbc;private final CommercialPricingService prices;
 public ConsumerPricingProjection(JdbcTemplate jdbc,CommercialPricingService prices){this.jdbc=jdbc;this.prices=prices;}
 public CommercialPrice sku(Long user,long sku,int quantity){return prices.price(new CommercialPriceRequest(user,sku,quantity,List.of()));}
 public long minimum(Long user,long spu){
  var ids=jdbc.queryForList("SELECT sku_id FROM sku WHERE spu_id=? AND status=1 ORDER BY sku_id",Long.class,spu);
  if(ids.isEmpty())throw ApiV1Exception.rejected("PRODUCT_UNAVAILABLE");
  long min=Long.MAX_VALUE;for(long id:ids)min=Math.min(min,sku(user,id,1).effectivePriceFee());return min;
 }
}
