package com.mall4j.cloud.api.multishop.dto;

import com.fasterxml.jackson.databind.JsonNode;

public record CouponAdminRequest(Long actorId,String couponId,Integer version,Integer pageNum,Integer pageSize,
                                 String keyword,String status,String idempotencyKey,String reason,JsonNode body) { }
