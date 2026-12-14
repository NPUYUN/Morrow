package com.mall4j.cloud.order.model;
public class AftersaleRestockOutbox {
    private String businessId,reason,status; private Long outboxId,aftersaleId,orderItemId,shopId,skuId; private Integer quantity;
    public Long getOutboxId(){return outboxId;} public void setOutboxId(Long v){outboxId=v;}
    public String getBusinessId(){return businessId;} public void setBusinessId(String v){businessId=v;}
    public String getReason(){return reason;} public void setReason(String v){reason=v;}
    public String getStatus(){return status;} public void setStatus(String v){status=v;}
    public Long getAftersaleId(){return aftersaleId;} public void setAftersaleId(Long v){aftersaleId=v;}
    public Long getOrderItemId(){return orderItemId;} public void setOrderItemId(Long v){orderItemId=v;}
    public Long getShopId(){return shopId;} public void setShopId(Long v){shopId=v;}
    public Long getSkuId(){return skuId;} public void setSkuId(Long v){skuId=v;}
    public Integer getQuantity(){return quantity;} public void setQuantity(Integer v){quantity=v;}
}
