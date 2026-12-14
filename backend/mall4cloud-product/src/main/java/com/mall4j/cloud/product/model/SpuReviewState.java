package com.mall4j.cloud.product.model;

public class SpuReviewState {
    private Long spuId;
    private Long shopId;
    private Integer status;
    private String reviewStatus;
    private String reviewReason;
    private Integer version;
    public Long getSpuId() { return spuId; }
    public void setSpuId(Long spuId) { this.spuId = spuId; }
    public Long getShopId() { return shopId; }
    public void setShopId(Long shopId) { this.shopId = shopId; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
    public String getReviewStatus() { return reviewStatus; }
    public void setReviewStatus(String reviewStatus) { this.reviewStatus = reviewStatus; }
    public String getReviewReason() { return reviewReason; }
    public void setReviewReason(String reviewReason) { this.reviewReason = reviewReason; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
