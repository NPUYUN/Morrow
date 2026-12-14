package com.mall4j.cloud.api.product.dto;

import java.util.List;

/** Internal order-detail lookup. IDs are strings to preserve Leaf precision over JSON. */
public class ReviewEligibilityQueryDTO {
    private String userId;
    private List<String> orderItemIds;

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public List<String> getOrderItemIds() { return orderItemIds; }
    public void setOrderItemIds(List<String> orderItemIds) { this.orderItemIds = orderItemIds; }
}
