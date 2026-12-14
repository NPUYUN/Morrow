package com.mall4j.cloud.api.product.vo;

import java.time.Instant;

/** Review facts only; callers must combine reviewable with their authoritative order state. */
public class OrderItemReviewEligibilityVO {
    private String orderItemId;
    private boolean reviewable;
    private String reviewId;
    private String status;
    private boolean appendReviewable;
    private Instant appendDeadline;
    private Integer version;

    public String getOrderItemId() { return orderItemId; }
    public void setOrderItemId(String orderItemId) { this.orderItemId = orderItemId; }
    public boolean isReviewable() { return reviewable; }
    public void setReviewable(boolean reviewable) { this.reviewable = reviewable; }
    public String getReviewId() { return reviewId; }
    public void setReviewId(String reviewId) { this.reviewId = reviewId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public boolean isAppendReviewable() { return appendReviewable; }
    public void setAppendReviewable(boolean appendReviewable) { this.appendReviewable = appendReviewable; }
    public Instant getAppendDeadline() { return appendDeadline; }
    public void setAppendDeadline(Instant appendDeadline) { this.appendDeadline = appendDeadline; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
