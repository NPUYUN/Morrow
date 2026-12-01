package com.mall4j.cloud.product.model;

import java.time.LocalDateTime;

/** Consumer product review. This is separate from the merchant SPU sale-review state. */
public class ConsumerReview {
    private Long reviewId;
    private Long orderItemId;
    private Long userId;
    private Long spuId;
    private Long shopId;
    private Integer rating;
    private Integer logisticsRating;
    private Integer serviceRating;
    private String content;
    private Boolean anonymous;
    private String nickname;
    private String avatarUrl;
    private String status;
    private String rejectionReason;
    private LocalDateTime createdAt;
    private LocalDateTime appendDeadline;
    private String appendContent;
    private LocalDateTime appendCreatedAt;
    private Integer version;

    public Long getReviewId() { return reviewId; }
    public void setReviewId(Long reviewId) { this.reviewId = reviewId; }
    public Long getOrderItemId() { return orderItemId; }
    public void setOrderItemId(Long orderItemId) { this.orderItemId = orderItemId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getSpuId() { return spuId; }
    public void setSpuId(Long spuId) { this.spuId = spuId; }
    public Long getShopId() { return shopId; }
    public void setShopId(Long shopId) { this.shopId = shopId; }
    public Integer getRating() { return rating; }
    public void setRating(Integer rating) { this.rating = rating; }
    public Integer getLogisticsRating() { return logisticsRating; }
    public void setLogisticsRating(Integer logisticsRating) { this.logisticsRating = logisticsRating; }
    public Integer getServiceRating() { return serviceRating; }
    public void setServiceRating(Integer serviceRating) { this.serviceRating = serviceRating; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public Boolean getAnonymous() { return anonymous; }
    public void setAnonymous(Boolean anonymous) { this.anonymous = anonymous; }
    public String getNickname() { return nickname; }
    public void setNickname(String nickname) { this.nickname = nickname; }
    public String getAvatarUrl() { return avatarUrl; }
    public void setAvatarUrl(String avatarUrl) { this.avatarUrl = avatarUrl; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getRejectionReason() { return rejectionReason; }
    public void setRejectionReason(String rejectionReason) { this.rejectionReason = rejectionReason; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getAppendDeadline() { return appendDeadline; }
    public void setAppendDeadline(LocalDateTime appendDeadline) { this.appendDeadline = appendDeadline; }
    public String getAppendContent() { return appendContent; }
    public void setAppendContent(String appendContent) { this.appendContent = appendContent; }
    public LocalDateTime getAppendCreatedAt() { return appendCreatedAt; }
    public void setAppendCreatedAt(LocalDateTime appendCreatedAt) { this.appendCreatedAt = appendCreatedAt; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
