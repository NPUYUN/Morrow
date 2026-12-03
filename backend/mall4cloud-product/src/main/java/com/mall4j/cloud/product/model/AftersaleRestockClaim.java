package com.mall4j.cloud.product.model;
public class AftersaleRestockClaim {
    private String businessId,status; private Long shopId,skuId; private Integer quantity;
    public String getBusinessId(){return businessId;} public void setBusinessId(String v){businessId=v;}
    public String getStatus(){return status;} public void setStatus(String v){status=v;}
    public Long getShopId(){return shopId;} public void setShopId(Long v){shopId=v;}
    public Long getSkuId(){return skuId;} public void setSkuId(Long v){skuId=v;}
    public Integer getQuantity(){return quantity;} public void setQuantity(Integer v){quantity=v;}
}
