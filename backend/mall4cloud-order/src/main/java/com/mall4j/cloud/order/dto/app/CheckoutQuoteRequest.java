package com.mall4j.cloud.order.dto.app;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.mall4j.cloud.order.dto.app.StrictIntegerLongDeserializer;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class CheckoutQuoteRequest extends StrictCheckoutRequest {
    @NotEmpty
    private List<String> cartItemIds;
    @NotBlank
    private String addressId;
    private String couponId;
    private List<String> couponIds;
    private boolean couponIdsPresent;
    private String platformCouponId;
    private Map<String, String> shopCouponIds;
    @JsonDeserialize(using = StrictIntegerLongDeserializer.class)
    private Long points;
    private Map<String, String> remarksByShop;
    private Map<String, Object> invoice;

    public List<String> getCartItemIds() { return cartItemIds; }
    public void setCartItemIds(List<String> cartItemIds) { this.cartItemIds = cartItemIds; }
    public String getAddressId() { return addressId; }
    public void setAddressId(String addressId) { this.addressId = addressId; }
    public String getCouponId() { return couponId; }
    public void setCouponId(String couponId) { this.couponId = couponId; }
    public List<String> getCouponIds() { return couponIds; }
    public void setCouponIds(List<String> couponIds) { this.couponIds = couponIds; this.couponIdsPresent = true; }
    @JsonIgnore
    public boolean isCouponIdsPresent() { return couponIdsPresent; }
    public String getPlatformCouponId() { return platformCouponId; }
    public void setPlatformCouponId(String platformCouponId) { this.platformCouponId = platformCouponId; }
    public Map<String, String> getShopCouponIds() { return shopCouponIds; }
    public void setShopCouponIds(Map<String, String> shopCouponIds) { this.shopCouponIds = shopCouponIds; }
    public Long getPoints() { return points; }
    public void setPoints(Long points) { this.points = points; }
    public Map<String, String> getRemarksByShop() { return remarksByShop; }
    public void setRemarksByShop(Map<String, String> remarksByShop) { this.remarksByShop = remarksByShop; }
    public Map<String, Object> getInvoice() { return invoice; }
    public void setInvoice(Map<String, Object> invoice) { this.invoice = invoice; }
}
