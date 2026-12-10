package com.mall4j.cloud.api.product.dto;
import java.util.List;
public record ConsumerCardQuery(String kind,List<Long> ids,Long shopId) { }
