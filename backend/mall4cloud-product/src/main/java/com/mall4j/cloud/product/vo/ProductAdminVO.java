package com.mall4j.cloud.product.vo;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/** Public v1 product projection; identifiers remain decimal strings. */
public class ProductAdminVO {
    private String spuId;
    private String shopId;
    private String shopName;
    private Long priceFee;
    private Long marketPriceFee;
    private String mainImgUrl;
    private Boolean hasStock;
    private Integer saleNum;
    private String saleStatus;
    private String categoryId;
    private String name;
    private String sellingPoint;
    private String imgUrls;
    private List<String> images;
    private String detail;
    private Integer totalStock;
    private List<Map<String, Object>> skus;
    private List<Map<String, Object>> attributes;
    private Object reviewSummary;
    private String reviewSummaryUnavailableReason;
    private String unavailableReason;
    private Object returnPolicy;
    private String reviewStatus;
    private String reviewReason;
    private Integer version;
    private OffsetDateTime updatedAt;
    private Map<String, Object> editable;

    public String getSpuId() { return spuId; }
    public void setSpuId(String spuId) { this.spuId = spuId; }
    public String getShopId() { return shopId; }
    public void setShopId(String shopId) { this.shopId = shopId; }
    public String getShopName() { return shopName; }
    public void setShopName(String shopName) { this.shopName = shopName; }
    public Long getPriceFee() { return priceFee; }
    public void setPriceFee(Long priceFee) { this.priceFee = priceFee; }
    public Long getMarketPriceFee() { return marketPriceFee; }
    public void setMarketPriceFee(Long marketPriceFee) { this.marketPriceFee = marketPriceFee; }
    public String getMainImgUrl() { return mainImgUrl; }
    public void setMainImgUrl(String mainImgUrl) { this.mainImgUrl = mainImgUrl; }
    public Boolean getHasStock() { return hasStock; }
    public void setHasStock(Boolean hasStock) { this.hasStock = hasStock; }
    public Integer getSaleNum() { return saleNum; }
    public void setSaleNum(Integer saleNum) { this.saleNum = saleNum; }
    public String getSaleStatus() { return saleStatus; }
    public void setSaleStatus(String saleStatus) { this.saleStatus = saleStatus; }
    public String getCategoryId() { return categoryId; }
    public void setCategoryId(String categoryId) { this.categoryId = categoryId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getSellingPoint() { return sellingPoint; }
    public void setSellingPoint(String sellingPoint) { this.sellingPoint = sellingPoint; }
    public String getImgUrls() { return imgUrls; }
    public void setImgUrls(String imgUrls) { this.imgUrls = imgUrls; }
    public List<String> getImages() { return images; }
    public void setImages(List<String> images) { this.images = images; }
    public String getDetail() { return detail; }
    public void setDetail(String detail) { this.detail = detail; }
    public Integer getTotalStock() { return totalStock; }
    public void setTotalStock(Integer totalStock) { this.totalStock = totalStock; }
    public List<Map<String, Object>> getSkus() { return skus; }
    public void setSkus(List<Map<String, Object>> skus) { this.skus = skus; }
    public List<Map<String, Object>> getAttributes() { return attributes; }
    public void setAttributes(List<Map<String, Object>> attributes) { this.attributes = attributes; }
    public Object getReviewSummary() { return reviewSummary; }
    public void setReviewSummary(Object reviewSummary) { this.reviewSummary = reviewSummary; }
    public String getReviewSummaryUnavailableReason() { return reviewSummaryUnavailableReason; }
    public void setReviewSummaryUnavailableReason(String value) { this.reviewSummaryUnavailableReason = value; }
    public String getUnavailableReason() { return unavailableReason; }
    public void setUnavailableReason(String unavailableReason) { this.unavailableReason = unavailableReason; }
    public Object getReturnPolicy() { return returnPolicy; }
    public void setReturnPolicy(Object returnPolicy) { this.returnPolicy = returnPolicy; }
    public String getReviewStatus() { return reviewStatus; }
    public void setReviewStatus(String reviewStatus) { this.reviewStatus = reviewStatus; }
    public String getReviewReason() { return reviewReason; }
    public void setReviewReason(String reviewReason) { this.reviewReason = reviewReason; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
    public Map<String, Object> getEditable() { return editable; }
    public void setEditable(Map<String, Object> editable) { this.editable = editable; }
}
