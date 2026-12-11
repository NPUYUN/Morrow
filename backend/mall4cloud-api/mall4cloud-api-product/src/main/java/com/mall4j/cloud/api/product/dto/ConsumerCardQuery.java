package com.mall4j.cloud.api.product.dto;
import java.util.List;
public record ConsumerCardQuery(String kind,List<Long> ids,Long shopId,Long userId) {
 public ConsumerCardQuery(String kind,List<Long> ids,Long shopId){this(kind,ids,shopId,null);}
}
