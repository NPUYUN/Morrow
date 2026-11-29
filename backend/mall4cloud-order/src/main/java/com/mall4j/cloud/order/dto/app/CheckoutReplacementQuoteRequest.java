package com.mall4j.cloud.order.dto.app;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.util.List;
import java.util.Map;

public class CheckoutReplacementQuoteRequest extends StrictCheckoutRequest {
    @NotBlank private String paymentGroupId;
    private List<String> orderIds;
    @NotBlank
    private String addressId;
    private String platformCouponId;
    private Map<String, String> shopCouponIds;
    @JsonDeserialize(using = StrictIntegerLongDeserializer.class)
    private Long points;
    private Map<String, Object> invoice;
    private Map<String, String> remarksByShop;
    @NotNull
    @JsonDeserialize(using = StrictIntegerLongDeserializer.class)
    private Long version;
    public String getPaymentGroupId() { return paymentGroupId; }
    public void setPaymentGroupId(String paymentGroupId) { this.paymentGroupId = paymentGroupId; }
    public List<String> getOrderIds() { return orderIds; }
    public void setOrderIds(List<String> orderIds) { this.orderIds = orderIds; }
    public String getAddressId() { return addressId; }
    public void setAddressId(String addressId) { this.addressId = addressId; }
    public String getPlatformCouponId() { return platformCouponId; }
    public void setPlatformCouponId(String platformCouponId) { this.platformCouponId = platformCouponId; }
    public Map<String, String> getShopCouponIds() { return shopCouponIds; }
    public void setShopCouponIds(Map<String, String> shopCouponIds) { this.shopCouponIds = shopCouponIds; }
    public Long getPoints() { return points; }
    public void setPoints(Long points) { this.points = points; }
    public Map<String, Object> getInvoice() { return invoice; }
    public void setInvoice(Map<String, Object> invoice) { this.invoice = invoice; }
    public Map<String, String> getRemarksByShop() { return remarksByShop; }
    public void setRemarksByShop(Map<String, String> remarksByShop) { this.remarksByShop = remarksByShop; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
}
