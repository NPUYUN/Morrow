package com.mall4j.cloud.order.dto.app;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.util.List;
import java.util.Map;

/** Local proposal DTO for the direct-buy quote extension. It intentionally has no client SPU, shop or price fields. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class BuyNowQuoteRequest extends StrictCheckoutRequest {
    @JsonDeserialize(using = StrictStringValueDeserializer.class)
    private String skuId;
    @JsonDeserialize(using = StrictBuyNowIntegerLongDeserializer.class)
    private Long count;
    @JsonDeserialize(using = StrictStringValueDeserializer.class)
    private String addressId;
    @JsonDeserialize(using = StrictStringValueDeserializer.class)
    private String couponId;
    private List<String> couponIds;
    private boolean couponIdsPresent;
    @JsonDeserialize(using = StrictStringValueDeserializer.class)
    private String platformCouponId;
    @JsonDeserialize(using = StrictStringMapDeserializer.class)
    private Map<String, String> shopCouponIds;
    @JsonDeserialize(using = StrictBuyNowIntegerLongDeserializer.class)
    private Long points;
    @JsonDeserialize(using = StrictStringMapDeserializer.class)
    private Map<String, String> remarksByShop;
    @JsonDeserialize(using = StrictInvoiceMapDeserializer.class)
    private Map<String, Object> invoice;

    public String getSkuId() { return skuId; }
    public void setSkuId(String skuId) { this.skuId = skuId; }
    public Long getCount() { return count; }
    public void setCount(Long count) { this.count = count; }
    public String getAddressId() { return addressId; }
    public void setAddressId(String addressId) { this.addressId = addressId; }
    public String getCouponId() { return couponId; }
    public void setCouponId(String couponId) { this.couponId = couponId; }
    public List<String> getCouponIds() { return couponIds; }
    public void setCouponIds(List<String> couponIds) { this.couponIds = couponIds; this.couponIdsPresent = true; }
    @JsonIgnore public boolean isCouponIdsPresent() { return couponIdsPresent; }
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

    /** Reuses v1 coupon compatibility and integer validation without creating a cart selection. */
    public CheckoutQuoteRequest pricingOptions() {
        CheckoutQuoteRequest options = new CheckoutQuoteRequest();
        options.setAddressId(addressId);
        options.setCouponId(couponId);
        if (couponIdsPresent) options.setCouponIds(couponIds);
        options.setPlatformCouponId(platformCouponId);
        options.setShopCouponIds(shopCouponIds);
        options.setPoints(points);
        options.setRemarksByShop(remarksByShop);
        options.setInvoice(invoice);
        return options;
    }
}
