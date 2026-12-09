package com.mall4j.cloud.order.model;

public class OrderItemMarketingAllocation {
    private Long orderItemId;
    private Long orderId;
    private Long userId;
    private Long shopId;
    private String quoteId;
    private Long goodsFee;
    private Long shopCouponFee;
    private Long platformCouponFee;
    private Long pointsFee;
    private Long paidGoodsFee;
    private String shopCouponInstanceId;
    private String platformCouponInstanceId;
    public Long getOrderItemId(){return orderItemId;} public void setOrderItemId(Long v){orderItemId=v;}
    public Long getOrderId(){return orderId;} public void setOrderId(Long v){orderId=v;}
    public Long getUserId(){return userId;} public void setUserId(Long v){userId=v;}
    public Long getShopId(){return shopId;} public void setShopId(Long v){shopId=v;}
    public String getQuoteId(){return quoteId;} public void setQuoteId(String v){quoteId=v;}
    public Long getGoodsFee(){return goodsFee;} public void setGoodsFee(Long v){goodsFee=v;}
    public Long getShopCouponFee(){return shopCouponFee;} public void setShopCouponFee(Long v){shopCouponFee=v;}
    public Long getPlatformCouponFee(){return platformCouponFee;} public void setPlatformCouponFee(Long v){platformCouponFee=v;}
    public Long getPointsFee(){return pointsFee;} public void setPointsFee(Long v){pointsFee=v;}
    public Long getPaidGoodsFee(){return paidGoodsFee;} public void setPaidGoodsFee(Long v){paidGoodsFee=v;}
    public String getShopCouponInstanceId(){return shopCouponInstanceId;} public void setShopCouponInstanceId(String v){shopCouponInstanceId=v;}
    public String getPlatformCouponInstanceId(){return platformCouponInstanceId;} public void setPlatformCouponInstanceId(String v){platformCouponInstanceId=v;}
}
