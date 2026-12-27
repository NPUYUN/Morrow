package com.mall4j.cloud.api.product.vo;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * Internal product availability result shared with cart and checkout.
 * Monetary values are integer RMB cents.
 */
public class ProductAvailabilityVO implements Serializable {
    private static final long serialVersionUID = 1L;

    private Long spuId;
    private Long shopId;
    private Long skuId;
    private String saleStatus;
    private Boolean available;
    private boolean outOfStock;
    private Integer availableStock;
    private Long skuPriceFee;
    private BigDecimal weightKg;
    private BigDecimal volumeM3;
    private String unavailableReason;

    public Long getSpuId() { return spuId; }
    public void setSpuId(Long spuId) { this.spuId = spuId; }
    public Long getShopId() { return shopId; }
    public void setShopId(Long shopId) { this.shopId = shopId; }
    public Long getSkuId() { return skuId; }
    public void setSkuId(Long skuId) { this.skuId = skuId; }
    public String getSaleStatus() { return saleStatus; }
    public void setSaleStatus(String saleStatus) { this.saleStatus = saleStatus; }
    public Boolean getAvailable() { return available; }
    public void setAvailable(Boolean available) { this.available = available; }
    public boolean isOutOfStock() { return outOfStock; }
    public void setOutOfStock(boolean outOfStock) { this.outOfStock = outOfStock; }
    public Integer getAvailableStock() { return availableStock; }
    public void setAvailableStock(Integer availableStock) { this.availableStock = availableStock; }
    public Long getSkuPriceFee() { return skuPriceFee; }
    public void setSkuPriceFee(Long skuPriceFee) { this.skuPriceFee = skuPriceFee; }
    public BigDecimal getWeightKg() { return weightKg; }
    public void setWeightKg(BigDecimal weightKg) { this.weightKg = weightKg; }
    public BigDecimal getVolumeM3() { return volumeM3; }
    public void setVolumeM3(BigDecimal volumeM3) { this.volumeM3 = volumeM3; }
    public String getUnavailableReason() { return unavailableReason; }
    public void setUnavailableReason(String unavailableReason) { this.unavailableReason = unavailableReason; }
}
