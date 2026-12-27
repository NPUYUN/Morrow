package com.mall4j.cloud.product.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.product.util.StrictIdStringDeserializer;
import com.mall4j.cloud.product.util.StrictStringDeserializer;
import com.mall4j.cloud.product.util.StrictIntegerDeserializer;
import com.mall4j.cloud.product.util.StrictBooleanDeserializer;

public class ProductWriteDTO extends StrictProductRequest {
    @NotBlank @Size(max=100) @JsonDeserialize(using=StrictStringDeserializer.class) private String name;
    @NotNull @Size(max=80) @JsonDeserialize(using=StrictStringDeserializer.class) private String sellingPoint;
    @NotBlank @Pattern(regexp="^[1-9][0-9]{0,18}$") @Size(max=19) @JsonDeserialize(using=StrictIdStringDeserializer.class) private String categoryId;
    @NotBlank @Pattern(regexp="^[1-9][0-9]{0,18}$") @Size(max=19) @JsonDeserialize(using=StrictIdStringDeserializer.class) private String shopCategoryId;
    @Pattern(regexp="^[1-9][0-9]{0,18}$") @Size(max=19) @JsonDeserialize(using=StrictIdStringDeserializer.class) private String brandId;
    @Size(max=80) @JsonDeserialize(using=StrictStringDeserializer.class)
    private String originPlace;
    @Size(max=10) @JsonDeserialize(using=StrictStringDeserializer.class)
    private String launchDate;
    private boolean originPlacePresent;
    private boolean launchDatePresent;
    @NotBlank @Pattern(regexp="^[1-9][0-9]{0,18}$") @Size(max=19) @JsonDeserialize(using=StrictIdStringDeserializer.class) private String mainImgFileId;
    @NotEmpty @Size(max=9) @JsonDeserialize(contentUsing=StrictIdStringDeserializer.class) private List<@NotBlank @Pattern(regexp="^[1-9][0-9]{0,18}$") String> imageFileIds;
    @NotNull @Size(max=100000) @JsonDeserialize(using=StrictStringDeserializer.class) private String detail;
    @NotNull @Size(max=100) @Valid private List<ProductAttrWriteDTO> spuAttrValues;
    @NotEmpty @Size(max=500) @Valid private List<ProductSkuWriteDTO> skuList;
    @NotNull @Min(0) @Max(999999) @JsonDeserialize(using=StrictIntegerDeserializer.class) private Integer seq;
    @NotNull @JsonDeserialize(using=StrictBooleanDeserializer.class) private Boolean supportsSevenDay;
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getSellingPoint() { return sellingPoint; }
    public void setSellingPoint(String sellingPoint) { this.sellingPoint = sellingPoint; }
    public String getCategoryId() { return categoryId; }
    public void setCategoryId(String categoryId) { this.categoryId = categoryId; }
    public String getShopCategoryId() { return shopCategoryId; }
    public void setShopCategoryId(String shopCategoryId) { this.shopCategoryId = shopCategoryId; }
    public String getBrandId() { return brandId; }
    public void setBrandId(String brandId) { this.brandId = brandId; }
    public String getOriginPlace() { return originPlace; }
    public void setOriginPlace(String originPlace) {
        this.originPlace = originPlace;
        originPlacePresent = true;
    }
    @JsonIgnore
    public boolean isOriginPlacePresent() { return originPlacePresent; }
    public String getLaunchDate() { return launchDate; }
    public void setLaunchDate(String launchDate) {
        this.launchDate = launchDate;
        launchDatePresent = true;
    }
    @JsonIgnore
    public boolean isLaunchDatePresent() { return launchDatePresent; }
    public String getMainImgFileId() { return mainImgFileId; }
    public void setMainImgFileId(String mainImgFileId) { this.mainImgFileId = mainImgFileId; }
    public List<String> getImageFileIds() { return imageFileIds; }
    public void setImageFileIds(List<String> imageFileIds) { this.imageFileIds = imageFileIds; }
    public String getDetail() { return detail; }
    public void setDetail(String detail) { this.detail = detail; }
    public List<ProductAttrWriteDTO> getSpuAttrValues() { return spuAttrValues; }
    public void setSpuAttrValues(List<ProductAttrWriteDTO> spuAttrValues) { this.spuAttrValues = spuAttrValues; }
    public List<ProductSkuWriteDTO> getSkuList() { return skuList; }
    public void setSkuList(List<ProductSkuWriteDTO> skuList) { this.skuList = skuList; }
    public Integer getSeq() { return seq; }
    public void setSeq(Integer seq) { this.seq = seq; }
    public Boolean getSupportsSevenDay() { return supportsSevenDay; }
    public void setSupportsSevenDay(Boolean supportsSevenDay) { this.supportsSevenDay = supportsSevenDay; }
}
