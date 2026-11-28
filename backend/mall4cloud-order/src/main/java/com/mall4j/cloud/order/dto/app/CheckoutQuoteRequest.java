package com.mall4j.cloud.order.dto.app;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;

public class CheckoutQuoteRequest {
    @NotEmpty
    private List<String> cartItemIds;
    @NotBlank
    private String addressId;
    private List<String> couponIds;
    private Long points;
    private Map<String, String> remarksByShop;
    private Map<String, Object> invoice;
    private String sourcePaymentGroupId;
    private List<String> sourceOrderIds;

    public List<String> getCartItemIds() { return cartItemIds; }
    public void setCartItemIds(List<String> cartItemIds) { this.cartItemIds = cartItemIds; }
    public String getAddressId() { return addressId; }
    public void setAddressId(String addressId) { this.addressId = addressId; }
    public List<String> getCouponIds() { return couponIds; }
    public void setCouponIds(List<String> couponIds) { this.couponIds = couponIds; }
    public Long getPoints() { return points; }
    public void setPoints(Long points) { this.points = points; }
    public Map<String, String> getRemarksByShop() { return remarksByShop; }
    public void setRemarksByShop(Map<String, String> remarksByShop) { this.remarksByShop = remarksByShop; }
    public Map<String, Object> getInvoice() { return invoice; }
    public void setInvoice(Map<String, Object> invoice) { this.invoice = invoice; }
    public String getSourcePaymentGroupId() { return sourcePaymentGroupId; }
    public void setSourcePaymentGroupId(String sourcePaymentGroupId) { this.sourcePaymentGroupId = sourcePaymentGroupId; }
    public List<String> getSourceOrderIds() { return sourceOrderIds; }
    public void setSourceOrderIds(List<String> sourceOrderIds) { this.sourceOrderIds = sourceOrderIds; }
}
