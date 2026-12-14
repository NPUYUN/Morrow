package com.mall4j.cloud.order.model;

/** Immutable server-side checkout fee snapshot for one child order. */
public class OrderSettlementSnapshot {
    private Long orderId;
    private Long userId;
    private Long shopId;
    private String quoteId;
    private Long goodsFee;
    private Long discountFee;
    private Long pointsFee;
    private Long freightFee;
    private Long payableFee;
    private String source;
    private String freightBasisJson;
    public String getFreightBasisJson() { return freightBasisJson; }
    public void setFreightBasisJson(String value) { freightBasisJson = value; }

    public Long getOrderId() { return orderId; }
    public void setOrderId(Long orderId) { this.orderId = orderId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getShopId() { return shopId; }
    public void setShopId(Long shopId) { this.shopId = shopId; }
    public String getQuoteId() { return quoteId; }
    public void setQuoteId(String quoteId) { this.quoteId = quoteId; }
    public Long getGoodsFee() { return goodsFee; }
    public void setGoodsFee(Long goodsFee) { this.goodsFee = goodsFee; }
    public Long getDiscountFee() { return discountFee; }
    public void setDiscountFee(Long discountFee) { this.discountFee = discountFee; }
    public Long getPointsFee() { return pointsFee; }
    public void setPointsFee(Long pointsFee) { this.pointsFee = pointsFee; }
    public Long getFreightFee() { return freightFee; }
    public void setFreightFee(Long freightFee) { this.freightFee = freightFee; }
    public Long getPayableFee() { return payableFee; }
    public void setPayableFee(Long payableFee) { this.payableFee = payableFee; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
}
