package com.mall4j.cloud.api.order.dto;

import java.util.List;

/** Internal, bounded query for product-owned review status. */
public class ProductReviewStatusQueryDTO {
    private Long userId;
    private List<Long> orderItemIds;
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public List<Long> getOrderItemIds() { return orderItemIds; }
    public void setOrderItemIds(List<Long> orderItemIds) { this.orderItemIds = orderItemIds; }
}
