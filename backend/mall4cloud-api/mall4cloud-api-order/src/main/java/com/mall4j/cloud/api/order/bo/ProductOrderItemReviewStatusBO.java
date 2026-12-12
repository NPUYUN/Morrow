package com.mall4j.cloud.api.order.bo;

import java.util.Date;

/** Review state only; order ownership/completion facts remain owned by mall4cloud-order. */
public class ProductOrderItemReviewStatusBO {
    private Long orderItemId;
    private Boolean hasPrimaryReview;
    private Boolean hasAppendReview;
    private Date primaryReviewCreatedAt;
    public Long getOrderItemId() { return orderItemId; }
    public void setOrderItemId(Long orderItemId) { this.orderItemId = orderItemId; }
    public Boolean getHasPrimaryReview() { return hasPrimaryReview; }
    public void setHasPrimaryReview(Boolean hasPrimaryReview) { this.hasPrimaryReview = hasPrimaryReview; }
    public Boolean getHasAppendReview() { return hasAppendReview; }
    public void setHasAppendReview(Boolean hasAppendReview) { this.hasAppendReview = hasAppendReview; }
    public Date getPrimaryReviewCreatedAt() { return primaryReviewCreatedAt; }
    public void setPrimaryReviewCreatedAt(Date primaryReviewCreatedAt) { this.primaryReviewCreatedAt = primaryReviewCreatedAt; }
}
