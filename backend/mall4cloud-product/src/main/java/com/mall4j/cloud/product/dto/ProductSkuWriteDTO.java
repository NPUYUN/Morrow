package com.mall4j.cloud.product.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.product.util.StrictIdStringDeserializer;
import com.mall4j.cloud.product.util.StrictIntegerDeserializer;
import com.mall4j.cloud.product.util.StrictLongIntegerDeserializer;
import com.mall4j.cloud.product.util.StrictStringDeserializer;

public class ProductSkuWriteDTO extends StrictProductRequest {
    @Pattern(regexp = "^[1-9][0-9]{0,18}$") @Size(max=19) @JsonDeserialize(using=StrictIdStringDeserializer.class) private String skuId;
    @NotBlank @Size(max=100) @JsonDeserialize(using=StrictStringDeserializer.class) private String skuName;
    @NotBlank @Size(max=500) @JsonDeserialize(using=StrictStringDeserializer.class) private String properties;
    @Min(0) @Max(1_000_000_000_000L) @JsonDeserialize(using=StrictLongIntegerDeserializer.class) private Long priceFee;
    @Min(0) @Max(1_000_000_000_000L) @JsonDeserialize(using=StrictLongIntegerDeserializer.class) private Long marketPriceFee;
    @Min(0) @Max(Integer.MAX_VALUE) @JsonDeserialize(using=StrictIntegerDeserializer.class) private Integer initialStock;
    @Pattern(regexp = "^[1-9][0-9]{0,18}$") @Size(max=19) @JsonDeserialize(using=StrictIdStringDeserializer.class) private String imgFileId;
    @NotBlank @Size(max=64) @JsonDeserialize(using=StrictStringDeserializer.class) private String merchantCode;
    @Pattern(regexp = "^(?:0|[1-9][0-9]{0,11})(?:\\.[0-9]{1,3})?$")
    @JsonDeserialize(using=StrictStringDeserializer.class)
    private String weightKg;
    @Pattern(regexp = "^(?:0|[1-9][0-9]{0,11})(?:\\.[0-9]{1,3})?$")
    @JsonDeserialize(using=StrictStringDeserializer.class)
    private String volumeM3;
    private boolean weightKgPresent;
    private boolean volumeM3Present;
    private List<Object> memberPrices;
    public String getSkuId() { return skuId; }
    public void setSkuId(String skuId) { this.skuId = skuId; }
    public String getSkuName() { return skuName; }
    public void setSkuName(String skuName) { this.skuName = skuName; }
    public String getProperties() { return properties; }
    public void setProperties(String properties) { this.properties = properties; }
    public Long getPriceFee() { return priceFee; }
    public void setPriceFee(Long priceFee) { this.priceFee = priceFee; }
    public Long getMarketPriceFee() { return marketPriceFee; }
    public void setMarketPriceFee(Long marketPriceFee) { this.marketPriceFee = marketPriceFee; }
    public Integer getInitialStock() { return initialStock; }
    public void setInitialStock(Integer initialStock) { this.initialStock = initialStock; }
    public String getImgFileId() { return imgFileId; }
    public void setImgFileId(String imgFileId) { this.imgFileId = imgFileId; }
    public String getMerchantCode() { return merchantCode; }
    public void setMerchantCode(String merchantCode) { this.merchantCode = merchantCode; }
    public String getWeightKg() { return weightKg; }
    public void setWeightKg(String weightKg) { this.weightKg = weightKg; this.weightKgPresent = true; }
    public String getVolumeM3() { return volumeM3; }
    public void setVolumeM3(String volumeM3) { this.volumeM3 = volumeM3; this.volumeM3Present = true; }
    public boolean hasWeightKg() { return weightKgPresent; }
    public boolean hasVolumeM3() { return volumeM3Present; }
    public List<Object> getMemberPrices() { return memberPrices; }
    public void setMemberPrices(List<Object> memberPrices) { this.memberPrices = memberPrices; }
}
