package com.mall4j.cloud.api.multishop.dto;
import java.util.List;
public record ActivitySettlementRequest(Long userId,String eventKey,List<Long> orderItemIds) { }
